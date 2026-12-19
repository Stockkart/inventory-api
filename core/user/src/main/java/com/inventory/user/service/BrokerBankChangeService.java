package com.inventory.user.service;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.port.BrokerWithdrawalPort;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerBankChange;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerBankChangeRepository;
import com.inventory.user.domain.repository.BrokerBankChangeWriter;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.rest.dto.request.BankDetailsRequest;
import com.inventory.user.rest.dto.request.KycChangeRequest;
import com.inventory.user.rest.dto.response.BrokerBankChangeResponse;
import com.inventory.user.validation.BrokerKycValidator;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * An approved (or suspended) broker's KYC change (address, qualification, Aadhaar, bank; spec 8.1): stored as a pending change and applied
 * to the broker only when an admin approves. Plain Aadhaar and account numbers are never stored or logged.
 */
@Service
public class BrokerBankChangeService {

  @Autowired
  private BrokerBankChangeRepository changeRepository;
  @Autowired
  private BrokerUserRepository brokerUserRepository;
  @Autowired
  private BrokerKycValidator validator;
  @Autowired
  private FieldCipher fieldCipher;
  @Autowired
  private AuditService auditService;
  @Autowired
  private BrokerDirectory brokerDirectory;
  @Autowired
  private BrokerBankChangeWriter changeWriter;
  @Autowired
  private BrokerUserWriter brokerUserWriter;
  @Autowired
  private BrokerWithdrawalPort withdrawalPort;
  @Autowired
  private MongoTx mongoTx;

  Clock clock = Clock.systemUTC();

  /** Alias of the KYC change for bank fields only. */
  public BrokerBankChangeResponse submit(BrokerAuthentication auth, BankDetailsRequest request) {
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    return submit(auth, new KycChangeRequest(null, null, null, request.getBankHolderName(), request.getBankName(),
        request.getBankAccountNumber(), request.getIfsc()));
  }

  /**
   * Replaces the broker's pending change if there is one, so at most one is ever pending. Fields equal to the live
   * values are dropped; a request that changes nothing is refused.
   */
  public BrokerBankChangeResponse submit(BrokerAuthentication auth, KycChangeRequest request) {
    BrokerUser broker = auth.broker();
    if (broker.getStatus() != BrokerStatus.APPROVED && broker.getStatus() != BrokerStatus.SUSPENDED) {
      throw new ValidationException("Details cannot be changed in your current status");
    }
    if (broker.getKycSubmittedAt() == null) {
      throw new ValidationException("Submit your KYC first");
    }
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    BrokerBankChange change = changeRepository.findByBrokerIdAndStatus(broker.getId(), BrokerBankChange.PENDING)
        .orElseGet(() -> BrokerBankChange.builder().brokerId(broker.getId()).status(BrokerBankChange.PENDING).build());
    change.setAddress(null);
    change.setQualification(null);
    change.setAadhaarCipher(null);
    change.setAadhaarLast4(null);
    change.setHolderName(null);
    change.setBankName(null);
    change.setAccountCipher(null);
    change.setAccountLast4(null);
    change.setIfsc(null);
    if (request.getAddress() != null) {
      validator.validateAddress(request.getAddress());
      String address = request.getAddress().trim();
      change.setAddress(address.equals(broker.getAddress()) ? null : address);
    }
    if (request.getQualification() != null) {
      validator.validateQualification(request.getQualification());
      String qualification = request.getQualification().trim();
      change.setQualification(qualification.equals(broker.getQualification()) ? null : qualification);
    }
    if (request.getAadhaarNumber() != null) {
      validator.validateAadhaar(request.getAadhaarNumber());
      String aadhaar = BrokerKycValidator.digits(request.getAadhaarNumber());
      if (!sameSecret(broker.getAadhaarCipher(), broker.getAadhaarLast4(), aadhaar)) {
        change.setAadhaarCipher(fieldCipher.encrypt(aadhaar));
        change.setAadhaarLast4(FieldCipher.last4(aadhaar));
      }
    }
    if (request.getBankHolderName() != null || request.getBankName() != null
        || request.getBankAccountNumber() != null || request.getIfsc() != null) {
      validator.validateBank(request.getBankHolderName(), request.getBankName(), request.getBankAccountNumber(),
          request.getIfsc());
      String account = BrokerKycValidator.digits(request.getBankAccountNumber());
      String holder = request.getBankHolderName().trim();
      String bank = request.getBankName().trim();
      String ifsc = BrokerKycValidator.ifsc(request.getIfsc());
      if (!(holder.equals(broker.getBankHolderName()) && bank.equals(broker.getBankName())
          && ifsc.equals(broker.getIfsc())
          && sameSecret(broker.getBankAccountCipher(), broker.getBankAccountLast4(), account))) {
        change.setHolderName(holder);
        change.setBankName(bank);
        change.setAccountCipher(fieldCipher.encrypt(account));
        change.setAccountLast4(FieldCipher.last4(account));
        change.setIfsc(ifsc);
      }
    }
    if (change.getAddress() == null && change.getQualification() == null && change.getAadhaarCipher() == null
        && !change.touchesBank()) {
      throw new ValidationException("Nothing to change");
    }
    change.setRequestedAt(clock.instant());
    BrokerBankChange saved = changeRepository.save(change);
    audit(AuditUserType.BROKER, broker.getId(), "BROKER_BANK_CHANGE_REQUESTED", saved.getId(), null,
        AuditSource.BROKER_UI);
    return toResponse(saved, broker);
  }

  /** True when the live encrypted value already equals the new plain one (last four first, to skip most decrypts). */
  private boolean sameSecret(String cipher, String last4, String plain) {
    return cipher != null && FieldCipher.last4(plain).equals(last4) && plain.equals(fieldCipher.decrypt(cipher));
  }

  /** The broker's own pending change, if any. */
  public Optional<BrokerBankChangeResponse> pendingOf(BrokerAuthentication auth) {
    return changeRepository.findByBrokerIdAndStatus(auth.brokerId(), BrokerBankChange.PENDING)
        .map(c -> toResponse(c, auth.broker()));
  }

  public List<BrokerBankChangeResponse> list(String status) {
    List<BrokerBankChange> found = changeRepository.findByStatusOrderByRequestedAtAsc(
        StringUtils.hasText(status) ? status.trim().toUpperCase() : BrokerBankChange.PENDING);
    Map<String, BrokerUser> byId = new HashMap<>();
    brokerUserRepository.findAllById(found.stream().map(BrokerBankChange::getBrokerId).distinct().toList())
        .forEach(b -> byId.put(b.getId(), b));
    return found.stream().map(c -> {
      BrokerBankChangeResponse r = toResponse(c, byId.get(c.getBrokerId()));
      BrokerUser b = byId.get(c.getBrokerId());
      if (b != null) {
        r.setBrokerName(b.getName());
      }
      return r;
    }).toList();
  }

  public BrokerBankChangeResponse approve(String adminId, String id) {
    BrokerBankChange change = pending(id);
    BrokerUser broker = brokerUserRepository.findById(change.getBrokerId())
        .orElseThrow(() -> new ValidationException("Broker not found"));
    Instant now = clock.instant();
    // the decision, the open-request check and the new details are one unit; the conditional decide is the guard
    mongoTx.run(MongoTx.BROKER_BANK_CHANGE, broker.getId(), () -> {
      if (change.touchesBank() && withdrawalPort.hasOpenRequest(broker.getId())) {
        throw new ValidationException("A withdrawal request is open; decide it first");
      }
      requireDecided(changeWriter.decide(id, BrokerBankChange.APPROVED, null, adminId, now));
      if (!brokerUserWriter.applyKycChange(broker.getId(), change, now)) {
        throw new ValidationException("The broker's status changed; reload and try again");
      }
      return null;
    });
    applyTo(broker, change);
    decided(change, BrokerBankChange.APPROVED, null, adminId, now);
    audit(AuditUserType.ADMIN, adminId, "BROKER_BANK_CHANGE_APPROVED", id, null, AuditSource.ADMIN_UI);
    brokerDirectory.notify(broker.getId(), "Your bank details were updated",
        "Your new bank details were approved and are now used for withdrawals.");
    return toResponse(change, broker);
  }

  public BrokerBankChangeResponse reject(String adminId, String id, String reason) {
    if (!StringUtils.hasText(reason)) {
      throw new ValidationException("A reason is required to reject a bank change");
    }
    BrokerBankChange change = pending(id);
    Instant now = clock.instant();
    mongoTx.run(MongoTx.BROKER_BANK_CHANGE, change.getBrokerId(), () -> {
      requireDecided(changeWriter.decide(id, BrokerBankChange.REJECTED, reason.trim(), adminId, now));
      return null;
    });
    decided(change, BrokerBankChange.REJECTED, reason.trim(), adminId, now);
    audit(AuditUserType.ADMIN, adminId, "BROKER_BANK_CHANGE_REJECTED", id, reason.trim(), AuditSource.ADMIN_UI);
    brokerDirectory.notify(change.getBrokerId(), "Your bank change was rejected",
        "Your bank details change was rejected: " + reason.trim() + ". Your old details stay in use.");
    return toResponse(change, brokerUserRepository.findById(change.getBrokerId()).orElse(null));
  }

  private static void applyTo(BrokerUser broker, BrokerBankChange c) {
    if (c.getAddress() != null) {
      broker.setAddress(c.getAddress());
    }
    if (c.getQualification() != null) {
      broker.setQualification(c.getQualification());
    }
    if (c.getAadhaarCipher() != null) {
      broker.setAadhaarCipher(c.getAadhaarCipher());
      broker.setAadhaarLast4(c.getAadhaarLast4());
    }
    if (c.touchesBank()) {
      broker.setBankHolderName(c.getHolderName());
      broker.setBankName(c.getBankName());
      broker.setBankAccountCipher(c.getAccountCipher());
      broker.setBankAccountLast4(c.getAccountLast4());
      broker.setIfsc(c.getIfsc());
    }
  }

  private static void requireDecided(boolean won) {
    if (!won) {
      throw new ValidationException("This bank change was already decided");
    }
  }

  private BrokerBankChange pending(String id) {
    BrokerBankChange change = changeRepository.findById(id)
        .orElseThrow(() -> new ValidationException("Bank change not found"));
    if (!BrokerBankChange.PENDING.equals(change.getStatus())) {
      throw new ValidationException("This bank change was already decided");
    }
    return change;
  }

  private static void decided(BrokerBankChange change, String status, String reason, String adminId, Instant now) {
    change.setStatus(status);
    change.setRejectReason(reason);
    change.setDecidedAt(now);
    change.setDecidedByAdminId(adminId);
  }

  private void audit(AuditUserType type, String actorId, String action, String targetId, String reason,
      AuditSource source) {
    auditService.record(AuditEntry.builder().actorUserId(actorId).actorType(type).action(action)
        .targetType("BROKER_BANK_CHANGE").targetId(targetId).reason(reason).source(source).build());
  }

  private static BrokerBankChangeResponse toResponse(BrokerBankChange c, BrokerUser current) {
    BrokerBankChangeResponse.BrokerBankChangeResponseBuilder b = BrokerBankChangeResponse.builder()
        .id(c.getId()).brokerId(c.getBrokerId()).address(c.getAddress()).qualification(c.getQualification())
        .aadhaarMasked(c.getAadhaarLast4() == null ? null : "XXXX-XXXX-" + c.getAadhaarLast4()).holderName(c.getHolderName()).bankName(c.getBankName())
        .accountMasked(c.getAccountLast4() == null ? null : "••••" + c.getAccountLast4()).ifsc(c.getIfsc())
        .status(c.getStatus()).rejectReason(c.getRejectReason()).requestedAt(c.getRequestedAt())
        .decidedAt(c.getDecidedAt());
    if (current != null) {
      b.currentAddress(current.getAddress()).currentQualification(current.getQualification())
          .currentAadhaarMasked(current.getAadhaarLast4() == null ? null : "XXXX-XXXX-" + current.getAadhaarLast4())
          .currentHolderName(current.getBankHolderName()).currentBankName(current.getBankName())
          .currentAccountMasked(current.getBankAccountLast4() == null ? null : "••••" + current.getBankAccountLast4())
          .currentIfsc(current.getIfsc());
    }
    return b.build();
  }
}
