package com.inventory.user.domain.repository;

import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/** Field-level writes to {@code broker_users}, so concurrent requests never overwrite each other. */
@Component
public class BrokerUserWriter {

  @Autowired
  private MongoTemplate mongoTemplate;

  /**
   * Counts a failed sign-in. The attempt that reaches {@code maxAttempts} locks the account until
   * {@code now + lockFor} and starts a fresh count.
   *
   * @return true when this attempt locked the account
   */
  public boolean recordFailedLogin(String brokerId, Instant now, int maxAttempts, Duration lockFor) {
    BrokerUser after = mongoTemplate.findAndModify(
        byId(brokerId),
        new Update().inc("failedLoginCount", 1).set("updatedAt", now),
        FindAndModifyOptions.options().returnNew(true),
        BrokerUser.class);
    if (after == null || after.getFailedLoginCount() < maxAttempts) {
      return false;
    }
    mongoTemplate.updateFirst(
        new Query(Criteria.where("_id").is(brokerId).and("failedLoginCount").gte(maxAttempts)),
        new Update().set("failedLoginCount", 0).set("lockedUntil", now.plus(lockFor)),
        BrokerUser.class);
    return true;
  }

  public void recordSuccessfulLogin(String brokerId, Instant now) {
    mongoTemplate.updateFirst(byId(brokerId), new Update()
        .set("failedLoginCount", 0)
        .unset("lockedUntil")
        .set("lastLoginAt", now)
        .set("updatedAt", now), BrokerUser.class);
  }

  /** Replaces the password and clears any lockout. */
  public void setPassword(String brokerId, String passwordHash, Instant now) {
    mongoTemplate.updateFirst(byId(brokerId), new Update()
        .set("passwordHash", passwordHash)
        .set("failedLoginCount", 0)
        .unset("lockedUntil")
        .set("updatedAt", now), BrokerUser.class);
  }

  /** Puts a fresh invite token on a still-{@code INVITED} broker, voiding the old one. */
  public boolean setInviteToken(String brokerId, String tokenHash, Instant expiresAt, Instant now) {
    return mongoTemplate.updateFirst(
        new Query(Criteria.where("_id").is(brokerId).and("status").is(BrokerStatus.INVITED)),
        new Update().set("inviteTokenHash", tokenHash).set("inviteExpiresAt", expiresAt).set("updatedAt", now),
        BrokerUser.class).getModifiedCount() == 1;
  }

  /**
   * Accepts an invite: sets the password, moves {@code INVITED} to {@code PENDING} and spends the
   * token. False when the token is unknown, already used, replaced or expired (only one of two
   * concurrent uses wins).
   */
  public boolean completeInvite(String brokerId, String tokenHash, String passwordHash, Instant now) {
    return mongoTemplate.updateFirst(
        new Query(Criteria.where("_id").is(brokerId)
            .and("status").is(BrokerStatus.INVITED)
            .and("inviteTokenHash").is(tokenHash)
            .and("inviteExpiresAt").gt(now)),
        new Update()
            .set("passwordHash", passwordHash)
            .set("status", BrokerStatus.PENDING)
            .unset("inviteTokenHash")
            .unset("inviteExpiresAt")
            .set("failedLoginCount", 0)
            .set("updatedAt", now),
        BrokerUser.class).getModifiedCount() == 1;
  }

  public void startPasswordReset(String brokerId, String resetTokenHash, Instant expiresAt, Instant now) {
    mongoTemplate.updateFirst(byId(brokerId), new Update()
        .set("resetTokenHash", resetTokenHash)
        .set("resetTokenExpiresAt", expiresAt)
        .set("updatedAt", now), BrokerUser.class);
  }

  /** Sets the password chosen through a reset link and spends the token; false when already used. */
  public boolean completePasswordReset(String brokerId, String resetTokenHash, String passwordHash, Instant now) {
    return mongoTemplate.updateFirst(
        new Query(Criteria.where("_id").is(brokerId).and("resetTokenHash").is(resetTokenHash)
            .and("resetTokenExpiresAt").gt(now)),
        new Update()
            .set("passwordHash", passwordHash)
            .unset("resetTokenHash")
            .unset("resetTokenExpiresAt")
            .set("failedLoginCount", 0)
            .unset("lockedUntil")
            .set("updatedAt", now),
        BrokerUser.class).getModifiedCount() == 1;
  }

  /**
   * Moves a broker from {@code expected} to {@code next} only while it is still in {@code expected}.
   * A null {@code reason} clears the stored reason; a non-null {@code approvedByAdminId} stamps the approval.
   *
   * @return false when another request changed the status first
   */
  public boolean transitionStatus(String brokerId, BrokerStatus expected, BrokerStatus next, String reason,
      Instant now, String approvedByAdminId) {
    Update update = new Update().set("status", next).set("updatedAt", now);
    if (reason == null) {
      update.unset("statusReason");
    } else {
      update.set("statusReason", reason);
    }
    if (approvedByAdminId != null) {
      update.set("approvedAt", now).set("approvedByAdminId", approvedByAdminId);
    }
    return mongoTemplate.updateFirst(
        new Query(Criteria.where("_id").is(brokerId).and("status").is(expected)), update, BrokerUser.class)
        .getModifiedCount() == 1;
  }

  public boolean setWithdrawalsBlocked(String brokerId, boolean blocked, String reason, Instant now) {
    Update update = new Update().set("withdrawalsBlocked", blocked).set("updatedAt", now);
    if (blocked) {
      update.set("withdrawalsBlockedReason", reason);
    } else {
      update.unset("withdrawalsBlockedReason");
    }
    return mongoTemplate.updateFirst(byId(brokerId), update, BrokerUser.class).getMatchedCount() == 1;
  }

  /** Writes the first KYC and bank details, only while the broker is still {@code PENDING}. */
  public boolean submitKyc(BrokerUser kyc, Instant now) {
    return mongoTemplate.updateFirst(
        new Query(Criteria.where("_id").is(kyc.getId()).and("status").is(BrokerStatus.PENDING)),
        new Update()
            .set("address", kyc.getAddress())
            .set("qualification", kyc.getQualification())
            .set("aadhaarCipher", kyc.getAadhaarCipher())
            .set("aadhaarLast4", kyc.getAadhaarLast4())
            .set("bankHolderName", kyc.getBankHolderName())
            .set("bankName", kyc.getBankName())
            .set("bankAccountCipher", kyc.getBankAccountCipher())
            .set("bankAccountLast4", kyc.getBankAccountLast4())
            .set("ifsc", kyc.getIfsc())
            .set("kycSubmittedAt", kyc.getKycSubmittedAt())
            .set("updatedAt", now),
        BrokerUser.class).getModifiedCount() == 1;
  }

  /** Puts approved bank details on the broker (the account number stays encrypted). */
  public void setBank(String brokerId, String holderName, String bankName, String accountCipher, String last4,
      String ifsc, Instant now) {
    mongoTemplate.updateFirst(byId(brokerId), new Update()
        .set("bankHolderName", holderName)
        .set("bankName", bankName)
        .set("bankAccountCipher", accountCipher)
        .set("bankAccountLast4", last4)
        .set("ifsc", ifsc)
        .set("updatedAt", now), BrokerUser.class);
  }

  private static Query byId(String brokerId) {
    return new Query(Criteria.where("_id").is(brokerId));
  }
}
