package com.inventory.user.service;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.domain.model.BrokerSession;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerSessionRepository;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.mapper.BrokerMapper;
import com.inventory.user.rest.dto.request.AdminChangePasswordRequest;
import com.inventory.user.rest.dto.request.BrokerLoginRequest;
import com.inventory.user.rest.dto.response.BrokerLoginResponse;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.validation.AdminUserValidator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Sign-in and sessions for brokers, built like {@link AdminAuthService}. Every status except an
 * unaccepted invite can sign in (rejected and suspended brokers still read their own data); what a
 * status may do is decided by the endpoints. Admin and shop tokens are never accepted here.
 */
@Service
@Slf4j
public class BrokerAuthService {

  public static final Duration SESSION_LENGTH = Duration.ofHours(12);
  static final int MAX_FAILED_ATTEMPTS = 20;
  static final Duration LOCKOUT = Duration.ofMinutes(15);
  static final String BAD_CREDENTIALS = AdminAuthService.BAD_CREDENTIALS;

  static final String TARGET_TYPE = "BROKER_USER";
  static final String ACTION_SIGNED_IN = "BROKER_SIGNED_IN";
  static final String ACTION_SIGN_IN_FAILED = "BROKER_SIGN_IN_FAILED";
  static final String ACTION_LOCKED = "BROKER_LOCKED";
  static final String ACTION_SIGNED_OUT = "BROKER_SIGNED_OUT";
  static final String ACTION_PASSWORD_CHANGED = "BROKER_PASSWORD_CHANGED";

  @Autowired
  private BrokerUserRepository brokerUserRepository;
  @Autowired
  private BrokerSessionRepository sessionRepository;
  @Autowired
  private BrokerUserWriter brokerUserWriter;
  @Autowired
  private PasswordEncoder passwordEncoder;
  @Autowired
  private AdminSignInLimiter signInLimiter;
  @Autowired
  private AdminUserValidator adminUserValidator;
  @Autowired
  private AuditService auditService;

  Clock clock = Clock.systemUTC();

  private volatile String dummyHash;

  public BrokerLoginResponse login(BrokerLoginRequest request, String clientAddress) {
    String email = AdminCredentials.normalizeEmail(request == null ? null : request.getEmail());
    String password = request == null || request.getPassword() == null ? "" : request.getPassword();
    signInLimiter.checkAllowed(clientAddress, email);
    Instant now = clock.instant();

    Optional<BrokerUser> found = email == null ? Optional.empty() : brokerUserRepository.findByEmail(email);
    if (found.isEmpty()) {
      passwordEncoder.matches(password, dummyHash());
      throw refused(clientAddress, email);
    }
    BrokerUser broker = found.get();
    // an INVITED broker has no password yet: compare against the dummy so the cost is the same
    String hash = broker.getPasswordHash() == null ? dummyHash() : broker.getPasswordHash();
    boolean passwordMatches = !password.isEmpty() && passwordEncoder.matches(password, hash)
        && broker.getPasswordHash() != null;
    if (broker.isLockedAt(now)) {
      throw refused(clientAddress, email);
    }
    if (!passwordMatches) {
      if (broker.getPasswordHash() != null) {
        boolean locked = brokerUserWriter.recordFailedLogin(broker.getId(), now, MAX_FAILED_ATTEMPTS, LOCKOUT);
        auditSystem(locked ? ACTION_LOCKED : ACTION_SIGN_IN_FAILED, broker.getId());
        if (locked) {
          log.warn("Broker {} locked for {} after {} failed sign-ins", broker.getId(), LOCKOUT, MAX_FAILED_ATTEMPTS);
        }
      }
      throw refused(clientAddress, email);
    }

    brokerUserWriter.recordSuccessfulLogin(broker.getId(), now);
    broker.setLastLoginAt(now);
    String token = AdminCredentials.newSessionToken();
    BrokerSession session = sessionRepository.save(BrokerSession.builder()
        .tokenHash(AdminCredentials.hashToken(token))
        .brokerId(broker.getId())
        .createdAt(now)
        .expiresAt(now.plus(SESSION_LENGTH))
        .build());
    audit(ACTION_SIGNED_IN, broker.getId());
    return new BrokerLoginResponse(token, session.getExpiresAt(), BrokerMapper.toResponse(broker));
  }

  /** Signs a broker in without a password check, for a freshly accepted invite. */
  BrokerLoginResponse startSession(BrokerUser broker) {
    Instant now = clock.instant();
    String token = AdminCredentials.newSessionToken();
    BrokerSession session = sessionRepository.save(BrokerSession.builder()
        .tokenHash(AdminCredentials.hashToken(token))
        .brokerId(broker.getId())
        .createdAt(now)
        .expiresAt(now.plus(SESSION_LENGTH))
        .build());
    return new BrokerLoginResponse(token, session.getExpiresAt(), BrokerMapper.toResponse(broker));
  }

  /** Resolves a bearer token to a broker's live session, or throws 401. */
  public BrokerAuthentication authenticate(String token) {
    if (token == null || token.isBlank()) {
      throw signInAgain();
    }
    BrokerSession session = sessionRepository.findByTokenHash(AdminCredentials.hashToken(token))
        .orElseThrow(BrokerAuthService::signInAgain);
    if (session.isExpiredAt(clock.instant())) {
      sessionRepository.deleteById(session.getId());
      throw signInAgain();
    }
    BrokerUser broker = brokerUserRepository.findById(session.getBrokerId())
        .orElseThrow(BrokerAuthService::signInAgain);
    return new BrokerAuthentication(broker, session);
  }

  public void logout(BrokerAuthentication auth) {
    sessionRepository.deleteById(auth.session().getId());
    audit(ACTION_SIGNED_OUT, auth.brokerId());
  }

  /** Sets the broker's own password and signs out their other sessions. */
  public BrokerResponse changePassword(BrokerAuthentication auth, AdminChangePasswordRequest request) {
    BrokerUser broker = auth.broker();
    adminUserValidator.validateChangePassword(request);
    if (!passwordEncoder.matches(request.getCurrentPassword(), broker.getPasswordHash())) {
      throw new ValidationException("Current password is incorrect");
    }
    String next = request.getNewPassword();
    if (passwordEncoder.matches(next, broker.getPasswordHash())) {
      throw new ValidationException("Choose a password different from the current one");
    }
    brokerUserWriter.setPassword(broker.getId(), passwordEncoder.encode(next), clock.instant());
    sessionRepository.deleteByBrokerIdAndIdNot(broker.getId(), auth.session().getId());
    audit(ACTION_PASSWORD_CHANGED, broker.getId());
    return BrokerMapper.toResponse(broker);
  }

  private AuthenticationException refused(String clientAddress, String email) {
    signInLimiter.recordFailure(clientAddress, email);
    return new AuthenticationException(ErrorCode.INVALID_CREDENTIALS, BAD_CREDENTIALS);
  }

  private String dummyHash() {
    String hash = dummyHash;
    if (hash == null) {
      hash = passwordEncoder.encode(AdminCredentials.newSessionToken());
      dummyHash = hash;
    }
    return hash;
  }

  private void audit(String action, String brokerId) {
    auditService.record(AuditEntry.builder()
        .actorUserId(brokerId)
        .actorType(AuditUserType.BROKER)
        .action(action)
        .targetType(TARGET_TYPE)
        .targetId(brokerId)
        .source(AuditSource.BROKER_UI)
        .build());
  }

  /** Failed sign-ins: nobody is signed in, so the entry has no actor. */
  private void auditSystem(String action, String brokerId) {
    auditService.record(AuditEntry.builder()
        .actorType(AuditUserType.SYSTEM)
        .action(action)
        .targetType(TARGET_TYPE)
        .targetId(brokerId)
        .source(AuditSource.SYSTEM)
        .build());
  }

  private static AuthenticationException signInAgain() {
    return new AuthenticationException(ErrorCode.UNAUTHORIZED, "Broker session is missing or expired; sign in again");
  }
}
