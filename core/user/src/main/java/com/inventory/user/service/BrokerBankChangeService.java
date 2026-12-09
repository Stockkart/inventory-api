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
 * An approved (or suspended) broker's bank-detail change (spec 8.1): stored as a pending change and applied
 * to the broker only when an admin approves. Plain account numbers are never stored or logged.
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

  /** Replaces the broker's pending change if there is one, so at most one is ever pending. */
  public BrokerBankChangeResponse submit(BrokerAuthentication auth, BankDetailsRequest request) {
    BrokerUser broker = auth.broker();
    if (broker.getStatus() != BrokerStatus.APPROVED && broker.getStatus() != BrokerStatus.SUSPENDED) {
      throw new ValidationException("Bank details cannot be changed in your current status");
    }
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    validator.validateBank(request.getBankHolderName(), request.getBankName(), request.getBankAccountNumber(),
        request.getIfsc());
    String account = BrokerKycValidator.digits(request.getBankAccountNumber());
    BrokerBankChange change = changeRepository.findByBrokerIdAndStatus(broker.getId(), BrokerBankChange.PENDING)
        .orElseGet(() -> BrokerBankChange.builder().brokerId(broker.getId()).status(BrokerBankChange.PENDING).build());
    change.setHolderName(request.getBankHolderName().trim());
    change.setBankName(request.getBankName().trim());
    change.setAccountCipher(fieldCipher.encrypt(account));
    change.setAccountLast4(FieldCipher.last4(account));
    change.setIfsc(BrokerKycValidator.ifsc(request.getIfsc()));
    change.setRequestedAt(clock.instant());
    BrokerBankChange saved = changeRepository.save(change);
    audit(AuditUserType.BROKER, broker.getId(), "BROKER_BANK_CHANGE_REQUESTED", saved.getId(), null,
        AuditSource.BROKER_UI);
    return toResponse(saved, broker);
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
      if (withdrawalPort.hasOpenRequest(broker.getId())) {
        throw new ValidationException("A withdrawal request is open; decide it first");
      }
      requireDecided(changeWriter.decide(id, BrokerBankChange.APPROVED, null, adminId, now));
      brokerUserWriter.setBank(broker.getId(), change.getHolderName(), change.getBankName(),
          change.getAccountCipher(), change.getAccountLast4(), change.getIfsc(), now);
      return null;
    });
    broker.setBankHolderName(change.getHolderName());
    broker.setBankName(change.getBankName());
    broker.setBankAccountCipher(change.getAccountCipher());
    broker.setBankAccountLast4(change.getAccountLast4());
    broker.setIfsc(change.getIfsc());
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
        .id(c.getId()).brokerId(c.getBrokerId()).holderName(c.getHolderName()).bankName(c.getBankName())
        .accountMasked(c.getAccountLast4() == null ? null : "••••" + c.getAccountLast4()).ifsc(c.getIfsc())
        .status(c.getStatus()).rejectReason(c.getRejectReason()).requestedAt(c.getRequestedAt())
        .decidedAt(c.getDecidedAt());
    if (current != null) {
      b.currentHolderName(current.getBankHolderName()).currentBankName(current.getBankName())
          .currentAccountMasked(current.getBankAccountLast4() == null ? null : "••••" + current.getBankAccountLast4())
          .currentIfsc(current.getIfsc());
    }
    return b.build();
  }
}
