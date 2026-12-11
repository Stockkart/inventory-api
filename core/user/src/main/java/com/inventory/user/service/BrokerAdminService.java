package com.inventory.user.service;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.mapper.BrokerMapper;
import com.inventory.user.rest.dto.response.BrokerKycRevealResponse;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.validation.AdminUserValidator;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Admins approving, rejecting, suspending and inspecting brokers. Every change is audited with the admin as actor. */
@Service
public class BrokerAdminService {

  static final String TARGET_TYPE = "BROKER_USER";
  static final String CHANGED = "The broker changed meanwhile; reload and try again";

  @Autowired
  private BrokerUserRepository brokerUserRepository;
  @Autowired
  private BrokerUserWriter brokerUserWriter;
  @Autowired
  private FieldCipher fieldCipher;
  @Autowired
  private AdminUserValidator adminUserValidator;
  @Autowired
  private AuditService auditService;

  Clock clock = Clock.systemUTC();

  /** Masked list; {@code status} null means all. */
  public List<BrokerResponse> list(BrokerStatus status) {
    List<BrokerUser> brokers = status == null ? brokerUserRepository.findAll() : brokerUserRepository.findByStatus(status);
    return brokers.stream().map(BrokerMapper::toResponse).toList();
  }

  public BrokerResponse get(String id) {
    return BrokerMapper.toResponse(find(id));
  }

  public BrokerResponse approve(String id, String adminId) {
    BrokerUser b = find(id);
    if (b.getStatus() != BrokerStatus.PENDING) {
      throw new ValidationException("Only pending brokers can be approved");
    }
    if (b.getKycSubmittedAt() == null) {
      throw new ValidationException("KYC details have not been submitted yet");
    }
    if (b.getParentBrokerId() != null) {
      BrokerUser parent = brokerUserRepository.findById(b.getParentBrokerId()).orElse(null);
      if (parent == null || (parent.getStatus() != BrokerStatus.APPROVED && parent.getStatus() != BrokerStatus.SUSPENDED)) {
        // spec 8.1: only rejected or never-approved brokers cannot be parents; a suspended parent still earns
        throw new ValidationException("The parent broker must be approved first");
      }
    }
    Instant now = clock.instant();
    b.setApprovedAt(now);
    b.setApprovedByAdminId(adminId);
    return transition(b, BrokerStatus.APPROVED, null, null, "BROKER_APPROVED", adminId, now, adminId);
  }

  public BrokerResponse reject(String id, String reason, String adminId) {
    String why = requireReason(reason);
    BrokerUser b = find(id);
    if (b.getStatus() != BrokerStatus.PENDING) {
      throw new ValidationException("Only pending brokers can be rejected");
    }
    return transition(b, BrokerStatus.REJECTED, why, why, "BROKER_REJECTED", adminId, clock.instant(), null);
  }

  /** An invite nobody has accepted is closed, not deleted: the row and its audit trail stay. */
  public BrokerResponse withdrawInvite(String id, String reason, String adminId) {
    String why = requireReason(reason);
    BrokerUser b = find(id);
    if (b.getStatus() != BrokerStatus.INVITED) {
      throw new ValidationException("Only an invite that has not been accepted can be withdrawn");
    }
    return transition(b, BrokerStatus.REJECTED, why, why, "BROKER_INVITE_WITHDRAWN", adminId, clock.instant(), null);
  }

  public BrokerResponse suspend(String id, String reason, String adminId) {
    String why = requireReason(reason);
    BrokerUser b = find(id);
    if (b.getStatus() != BrokerStatus.APPROVED) {
      throw new ValidationException("Only approved brokers can be suspended");
    }
    return transition(b, BrokerStatus.SUSPENDED, why, why, "BROKER_SUSPENDED", adminId, clock.instant(), null);
  }

  public BrokerResponse reinstate(String id, String reason, String adminId) {
    String why = requireReason(reason);
    BrokerUser b = find(id);
    if (b.getStatus() != BrokerStatus.SUSPENDED) {
      throw new ValidationException("Only suspended brokers can be reinstated");
    }
    return transition(b, BrokerStatus.APPROVED, null, why, "BROKER_REINSTATED", adminId, clock.instant(), null);
  }

  /** Blocking needs a reason; unblocking clears it. */
  public BrokerResponse setWithdrawalsBlocked(String id, Boolean blocked, String reason, String adminId) {
    if (blocked == null) {
      throw new ValidationException("blocked is required");
    }
    String why = blocked ? requireReason(reason) : trimmed(reason);
    BrokerUser b = find(id);
    Instant now = clock.instant();
    if (!brokerUserWriter.setWithdrawalsBlocked(id, blocked, blocked ? why : null, now)) {
      throw new ValidationException(CHANGED);
    }
    b.setWithdrawalsBlocked(blocked);
    b.setWithdrawalsBlockedReason(blocked ? why : null);
    b.setUpdatedAt(now);
    audit(blocked ? "BROKER_WITHDRAWALS_BLOCKED" : "BROKER_WITHDRAWALS_UNBLOCKED", id, adminId, why,
        Map.of("withdrawalsBlocked", blocked));
    return BrokerMapper.toResponse(b);
  }

  /** Full Aadhaar and account number; the audit entry records the reveal, not the values. */
  public BrokerKycRevealResponse revealKyc(String id, String adminId) {
    BrokerUser b = find(id);
    if (b.getAadhaarCipher() == null || b.getBankAccountCipher() == null) {
      throw new ValidationException("KYC details have not been submitted yet");
    }
    BrokerKycRevealResponse response = new BrokerKycRevealResponse(
        fieldCipher.decrypt(b.getAadhaarCipher()), fieldCipher.decrypt(b.getBankAccountCipher()));
    audit("BROKER_KYC_REVEALED", id, adminId, null, null);
    return response;
  }

  /** Moves the status only from the one just read; another request's change is never overwritten. */
  private BrokerResponse transition(BrokerUser b, BrokerStatus next, String reason, String auditReason, String action, String adminId,
      Instant now, String approvedBy) {
    if (!brokerUserWriter.transitionStatus(b.getId(), b.getStatus(), next, reason, now, approvedBy)) {
      throw new ValidationException(CHANGED);
    }
    b.setStatus(next);
    b.setStatusReason(reason);
    b.setUpdatedAt(now);
    audit(action, b.getId(), adminId, auditReason, Map.of("status", String.valueOf(next)));
    return BrokerMapper.toResponse(b);
  }

  private void audit(String action, String targetId, String adminId, String reason, Map<String, Object> after) {
    auditService.record(AuditEntry.builder()
        .actorUserId(adminId)
        .actorType(AuditUserType.ADMIN)
        .action(action)
        .targetType(TARGET_TYPE)
        .targetId(targetId)
        .after(after)
        .reason(reason)
        .source(AuditSource.ADMIN_UI)
        .build());
  }

  private String requireReason(String reason) {
    String why = trimmed(reason);
    if (why == null) {
      throw new ValidationException("A reason is required");
    }
    adminUserValidator.validateReason(why);
    return why;
  }

  private static String trimmed(String raw) {
    return raw == null || raw.isBlank() ? null : raw.trim();
  }

  private BrokerUser find(String id) {
    return brokerUserRepository.findById(id)
        .orElseThrow(() -> new BaseException(ErrorCode.RESOURCE_NOT_FOUND, "Broker not found"));
  }
}
