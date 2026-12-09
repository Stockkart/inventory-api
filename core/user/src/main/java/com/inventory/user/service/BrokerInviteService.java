package com.inventory.user.service;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ValidationException;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.AdminUserRepository;
import com.inventory.user.domain.repository.BrokerSessionRepository;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.mapper.BrokerMapper;
import com.inventory.user.rest.dto.request.AcceptInviteRequest;
import com.inventory.user.rest.dto.request.AdminResetPasswordRequest;
import com.inventory.user.rest.dto.request.BrokerForgotPasswordRequest;
import com.inventory.user.rest.dto.request.BrokerInviteRequest;
import com.inventory.user.rest.dto.response.BrokerLoginResponse;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.validation.AdminUserValidator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Invites (by admin or by an approved parent broker), invite acceptance and password reset. Invite
 * and reset tokens are single use and only their SHA-256 is stored. Failures never say whether an
 * email or token exists.
 */
@Service
public class BrokerInviteService {

  static final Duration INVITE_LIFETIME = Duration.ofDays(7);
  static final Duration RESET_LIFETIME = Duration.ofHours(1);
  static final String INVITE_INVALID = "The invite link is invalid or has expired";
  static final String RESET_INVALID = "The reset link is invalid or has expired";
  static final String CANNOT_INVITE = "This email cannot be invited";
  static final String TARGET_TYPE = "BROKER_USER";
  static final String ACTION_INVITED = "BROKER_INVITED";
  static final String ACTION_INVITE_ACCEPTED = "BROKER_INVITE_ACCEPTED";
  static final String ACTION_PASSWORD_RESET_COMPLETED = "BROKER_PASSWORD_RESET_COMPLETED";

  @Autowired
  private BrokerUserRepository brokerUserRepository;
  @Autowired
  private BrokerSessionRepository sessionRepository;
  @Autowired
  private BrokerUserWriter brokerUserWriter;
  @Autowired
  private AdminUserRepository adminUserRepository;
  @Autowired
  private UserAccountRepository userAccountRepository;
  @Autowired
  private BrokerAuthService brokerAuthService;
  @Autowired
  private AdminSignInLimiter signInLimiter;
  @Autowired
  private AdminUserValidator adminUserValidator;
  @Autowired
  private PasswordEncoder passwordEncoder;
  @Autowired
  private AuditService auditService;
  @Autowired
  private Messaging messaging;

  /** The portal serves broker pages beside the admin ones, so links point at the admin app origin. */
  @Value("${admin.client.url:}")
  String adminClientUrl = "";

  Clock clock = Clock.systemUTC();

  public BrokerResponse inviteTopLevel(String adminId, BrokerInviteRequest request) {
    return invite(request, null, "ADMIN", adminId);
  }

  public BrokerResponse inviteChild(BrokerAuthentication inviter, BrokerInviteRequest request) {
    BrokerUser parent = inviter.broker();
    if (parent.getStatus() != BrokerStatus.APPROVED) {
      throw new ValidationException("Only approved brokers can invite");
    }
    return invite(request, parent, "BROKER", parent.getId());
  }

  /** The inviter's direct children that have not accepted yet. */
  public List<BrokerResponse> listInvites(BrokerAuthentication inviter) {
    return brokerUserRepository.findByParentBrokerId(inviter.brokerId()).stream()
        .filter(b -> b.getStatus() == BrokerStatus.INVITED)
        .map(BrokerMapper::toResponse)
        .toList();
  }

  public BrokerResponse resendAsAdmin(String brokerId, String adminId) {
    return resend(find(brokerId), AuditUserType.ADMIN, adminId);
  }

  public BrokerResponse resendAsBroker(BrokerAuthentication inviter, String brokerId) {
    BrokerUser target = find(brokerId);
    if (inviter.broker().getStatus() != BrokerStatus.APPROVED
        || !inviter.brokerId().equals(target.getParentBrokerId())) {
      throw new ValidationException("This invite cannot be resent");
    }
    return resend(target, AuditUserType.BROKER, inviter.brokerId());
  }

  public BrokerLoginResponse acceptInvite(AcceptInviteRequest request, String clientAddress) {
    signInLimiter.checkAllowed(clientAddress, null);
    if (request == null || !StringUtils.hasText(request.getToken())) {
      throw new ValidationException(INVITE_INVALID);
    }
    adminUserValidator.validatePassword(request.getPassword());
    Instant now = clock.instant();
    String tokenHash = AdminCredentials.hashToken(request.getToken().trim());
    BrokerUser broker = brokerUserRepository.findByInviteTokenHash(tokenHash)
        .filter(b -> b.getStatus() == BrokerStatus.INVITED)
        .filter(b -> b.getInviteExpiresAt() != null && b.getInviteExpiresAt().isAfter(now))
        .orElse(null);
    if (broker == null
        || !brokerUserWriter.completeInvite(broker.getId(), tokenHash,
            passwordEncoder.encode(request.getPassword()), now)) {
      signInLimiter.recordFailure(clientAddress, null);
      throw new ValidationException(INVITE_INVALID);
    }
    broker.setStatus(BrokerStatus.PENDING);
    audit(ACTION_INVITE_ACCEPTED, broker.getId(), AuditUserType.BROKER, broker.getId(), null);
    return brokerAuthService.startSession(broker);
  }

  /** Always succeeds from the caller's side; only an existing broker with a password gets an email. */
  public void forgotPassword(BrokerForgotPasswordRequest request, String clientAddress) {
    String email = AdminCredentials.normalizeEmail(request == null ? null : request.getEmail());
    signInLimiter.checkAllowed(clientAddress, email);
    if (email == null) {
      return;
    }
    BrokerUser broker = brokerUserRepository.findByEmail(email)
        .filter(b -> b.getPasswordHash() != null)
        .orElse(null);
    if (broker == null || !hasClientUrl()) {
      return;
    }
    Instant now = clock.instant();
    String token = AdminCredentials.newSessionToken();
    brokerUserWriter.startPasswordReset(broker.getId(), AdminCredentials.hashToken(token), now.plus(RESET_LIFETIME), now);
    messaging.sendEmail(broker.getEmail(), "Reset your StockKart broker password",
        "<p>Hello " + escape(broker.getName()) + ",</p>"
            + "<p>Choose a new password within one hour:</p>"
            + "<p><a href=\"" + base() + "/broker/reset-password?token=" + token + "\">Set a new password</a></p>"
            + "<p>If you did not ask for this, ignore this email.</p>",
        Map.of("kind", "BROKER_PASSWORD_RESET", "brokerId", broker.getId()));
  }

  public void completePasswordReset(AdminResetPasswordRequest request, String clientAddress) {
    signInLimiter.checkAllowed(clientAddress, null);
    if (request == null || !StringUtils.hasText(request.getToken())) {
      throw new ValidationException(RESET_INVALID);
    }
    adminUserValidator.validatePassword(request.getNewPassword());
    Instant now = clock.instant();
    String tokenHash = AdminCredentials.hashToken(request.getToken().trim());
    BrokerUser broker = brokerUserRepository.findByResetTokenHash(tokenHash)
        .filter(b -> b.getResetTokenExpiresAt() != null && b.getResetTokenExpiresAt().isAfter(now))
        .orElse(null);
    if (broker == null
        || !brokerUserWriter.completePasswordReset(broker.getId(), tokenHash,
            passwordEncoder.encode(request.getNewPassword()), now)) {
      signInLimiter.recordFailure(clientAddress, null);
      throw new ValidationException(RESET_INVALID);
    }
    sessionRepository.deleteByBrokerId(broker.getId());
    audit(ACTION_PASSWORD_RESET_COMPLETED, broker.getId(), AuditUserType.BROKER, broker.getId(), null);
  }

  private BrokerResponse invite(BrokerInviteRequest request, BrokerUser parent, String byType, String byId) {
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    adminUserValidator.validateEmail(request.getEmail());
    adminUserValidator.validateName(request.getName());
    requireClientUrl();
    String email = AdminCredentials.normalizeEmail(request.getEmail());
    if (brokerUserRepository.findByEmail(email).isPresent()
        || adminUserRepository.existsByEmail(email)
        || userAccountRepository.findByEmail(email).isPresent()) {
      return refused(request, email, byType);
    }
    Instant now = clock.instant();
    String token = AdminCredentials.newSessionToken();
    List<String> ancestors = new ArrayList<>();
    if (parent != null) {
      if (parent.getAncestorIds() != null) {
        ancestors.addAll(parent.getAncestorIds());
      }
      ancestors.add(parent.getId());
    }
    BrokerUser saved;
    try {
      saved = brokerUserRepository.save(BrokerUser.builder()
          .email(email)
          .name(request.getName().trim())
          .phone(request.getPhone() == null ? null : request.getPhone().trim())
          .status(BrokerStatus.INVITED)
          .parentBrokerId(parent == null ? null : parent.getId())
          .ancestorIds(ancestors)
          .invitedByType(byType)
          .invitedById(byId)
          .inviteTokenHash(AdminCredentials.hashToken(token))
          .inviteExpiresAt(now.plus(INVITE_LIFETIME))
          .createdAt(now)
          .updatedAt(now)
          .build());
    } catch (DuplicateKeyException e) {
      return refused(request, email, byType);
    }
    sendInvite(saved, token);
    audit(ACTION_INVITED, saved.getId(), "ADMIN".equals(byType) ? AuditUserType.ADMIN : AuditUserType.BROKER, byId,
        Map.of("email", email, "parentBrokerId", parent == null ? "" : parent.getId()));
    return BrokerMapper.toResponse(saved);
  }

  /**
   * Admins are told the email cannot be invited. A broker gets what a real invite looks like and
   * nothing is sent, so inviting never reveals whether an email is an admin, shop or broker account.
   */
  private BrokerResponse refused(BrokerInviteRequest request, String email, String byType) {
    if ("ADMIN".equals(byType)) {
      throw new ValidationException(CANNOT_INVITE);
    }
    return BrokerResponse.builder().id(UUID.randomUUID().toString()).email(email).name(request.getName().trim())
        .phone(request.getPhone() == null ? null : request.getPhone().trim()).status(BrokerStatus.INVITED).build();
  }

  private BrokerResponse resend(BrokerUser target, AuditUserType actorType, String actorId) {
    if (target.getStatus() != BrokerStatus.INVITED) {
      throw new ValidationException("This invite cannot be resent");
    }
    requireClientUrl();
    Instant now = clock.instant();
    String token = AdminCredentials.newSessionToken();
    if (!brokerUserWriter.setInviteToken(target.getId(), AdminCredentials.hashToken(token),
        now.plus(INVITE_LIFETIME), now)) {
      throw new ValidationException("This invite cannot be resent");
    }
    sendInvite(target, token);
    audit(ACTION_INVITED, target.getId(), actorType, actorId, Map.of("resent", true));
    return BrokerMapper.toResponse(target);
  }

  private void sendInvite(BrokerUser broker, String token) {
    messaging.sendEmail(broker.getEmail(), "You are invited to the StockKart broker network",
        "<p>Hello " + escape(broker.getName()) + ",</p>"
            + "<p>You have been invited to join the StockKart broker network. Set your password within "
            + "7 days:</p><p><a href=\"" + base() + "/broker/accept-invite?token=" + token
            + "\">Accept the invite</a></p>",
        Map.of("kind", ACTION_INVITED, "brokerId", broker.getId()));
  }

  private BrokerUser find(String brokerId) {
    return brokerUserRepository.findById(brokerId)
        .orElseThrow(() -> new ValidationException("This invite cannot be resent"));
  }

  private void requireClientUrl() {
    if (!hasClientUrl()) {
      throw new ValidationException("Invite emails need the admin app address (ADMIN_CLIENT_URL)");
    }
  }

  private boolean hasClientUrl() {
    return adminClientUrl != null && !adminClientUrl.isBlank();
  }

  private String base() {
    return adminClientUrl.replaceAll("/+$", "");
  }

  private void audit(String action, String targetId, AuditUserType actorType, String actorId, Map<String, Object> after) {
    auditService.record(AuditEntry.builder()
        .actorUserId(actorId)
        .actorType(actorType)
        .action(action)
        .targetType(TARGET_TYPE)
        .targetId(targetId)
        .after(after)
        .source(actorType == AuditUserType.ADMIN ? AuditSource.ADMIN_UI : AuditSource.BROKER_UI)
        .build());
  }

  private static String escape(String text) {
    return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
