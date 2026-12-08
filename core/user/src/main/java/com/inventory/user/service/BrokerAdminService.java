package com.inventory.user.service;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.domain.model.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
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

  @Autowired
  private BrokerUserRepository brokerUserRepository;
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
      if (parent == null || parent.getStatus() != BrokerStatus.APPROVED) {
        throw new ValidationException("The parent broker must be approved first");
      }
    }
    Instant now = clock.instant();
    b.setStatus(BrokerStatus.APPROVED);
    b.setStatusReason(null);
    b.setApprovedAt(now);
    b.setApprovedByAdminId(adminId);
    return change(b, "BROKER_APPROVED", adminId, now, null, null);
  }

  public BrokerResponse reject(String id, String reason, String adminId) {
    String why = requireReason(reason);
    BrokerUser b = find(id);
    if (b.getStatus() != BrokerStatus.PENDING) {
      throw new ValidationException("Only pending brokers can be rejected");
    }
    b.setStatus(BrokerStatus.REJECTED);
    b.setStatusReason(why);
    return change(b, "BROKER_REJECTED", adminId, clock.instant(), why, null);
  }

  public BrokerResponse suspend(String id, String reason, String adminId) {
    String why = requireReason(reason);
    BrokerUser b = find(id);
    if (b.getStatus() != BrokerStatus.APPROVED) {
      throw new ValidationException("Only approved brokers can be suspended");
    }
    b.setStatus(BrokerStatus.SUSPENDED);
    b.setStatusReason(why);
    return change(b, "BROKER_SUSPENDED", adminId, clock.instant(), why, null);
  }

  public BrokerResponse reinstate(String id, String reason, String adminId) {
    String why = requireReason(reason);
    BrokerUser b = find(id);
    if (b.getStatus() != BrokerStatus.SUSPENDED) {
      throw new ValidationException("Only suspended brokers can be reinstated");
    }
    b.setStatus(BrokerStatus.APPROVED);
    b.setStatusReason(null);
    return change(b, "BROKER_REINSTATED", adminId, clock.instant(), why, null);
  }

  /** Blocking needs a reason; unblocking clears it. */
  public BrokerResponse setWithdrawalsBlocked(String id, Boolean blocked, String reason, String adminId) {
    if (blocked == null) {
      throw new ValidationException("blocked is required");
    }
    String why = blocked ? requireReason(reason) : trimmed(reason);
    BrokerUser b = find(id);
    b.setWithdrawalsBlocked(blocked);
    b.setWithdrawalsBlockedReason(blocked ? why : null);
    return change(b, blocked ? "BROKER_WITHDRAWALS_BLOCKED" : "BROKER_WITHDRAWALS_UNBLOCKED", adminId,
        clock.instant(), why, Map.of("withdrawalsBlocked", blocked));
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

  private BrokerResponse change(BrokerUser b, String action, String adminId, Instant now, String reason,
      Map<String, Object> after) {
    b.setUpdatedAt(now);
    BrokerUser saved = brokerUserRepository.save(b);
    audit(action, saved.getId(), adminId, reason,
        after != null ? after : Map.of("status", String.valueOf(saved.getStatus())));
    return BrokerMapper.toResponse(saved);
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
