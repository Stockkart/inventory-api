package com.inventory.user.service.signup;

import com.inventory.user.domain.model.SignupOtp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/**
 * Sign-up codes ({@code signup_otps}) and the per-e-mail daily send count ({@code
 * signup_otp_sends}). Every step that limits guessing is one atomic Mongo operation. Indexes (TTL on
 * both, unique {@code email}) come from the owner script, not from code.
 */
@Component
public class SignupOtpStore {

  public static final String SENDS_COLLECTION = "signup_otp_sends";
  static final int MAX_TRIES = 5;
  static final int MAX_SENDS_PER_DAY = 5;
  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

  @Autowired
  private MongoTemplate mongoTemplate;

  /**
   * Takes one of the e-mail's 5 sends for this IST day. Kept apart from the code record, so
   * deleting or expiring a code never gives sends back.
   *
   * @return false when the 5 are used (the upsert then hits the existing {@code _id})
   */
  public boolean takeSend(String email, LocalDate istDay) {
    Query query = Query.query(Criteria.where("_id").is(email + "|" + istDay).and("count").lt(MAX_SENDS_PER_DAY));
    Update update = new Update()
        .inc("count", 1)
        .setOnInsert("expiresAt", istDay.plusDays(2).atStartOfDay(IST).toInstant());
    try {
      return mongoTemplate.findAndModify(query, update, FindAndModifyOptions.options().upsert(true).returnNew(true),
          Document.class, SENDS_COLLECTION) != null;
    } catch (DuplicateKeyException e) {
      return false;
    }
  }

  /** Writes the latest code and sign-up fields for the e-mail; a resend gets its 5 tries back. */
  public void upsert(SignupOtp record) {
    Update update = new Update()
        .set("otpHash", record.getOtpHash())
        .set("passwordHash", record.getPasswordHash())
        .set("name", record.getName())
        .set("phone", record.getPhone())
        .set("shopId", record.getShopId())
        .set("role", record.getRole())
        .set("lastSentAt", record.getLastSentAt())
        .set("expiresAt", record.getExpiresAt())
        .set("attempts", 0);
    mongoTemplate.upsert(byEmail(record.getEmail()), update, SignupOtp.class);
  }

  public Optional<SignupOtp> findByEmail(String email) {
    return Optional.ofNullable(mongoTemplate.findOne(byEmail(email), SignupOtp.class));
  }

  /** Spends one try before the code is compared; empty when none is left or the code expired. */
  public Optional<SignupOtp> takeTry(String email, Instant now) {
    Query query = Query.query(Criteria.where("email").is(email)
        .and("attempts").lt(MAX_TRIES)
        .and("expiresAt").gt(now));
    return Optional.ofNullable(mongoTemplate.findAndModify(query, new Update().inc("attempts", 1),
        FindAndModifyOptions.options().returnNew(true), SignupOtp.class));
  }

  /** Removes the record only if it still holds this code: of two parallel right answers one wins. */
  public Optional<SignupOtp> claim(String id, String otpHash) {
    Query query = Query.query(Criteria.where("_id").is(id).and("otpHash").is(otpHash));
    return Optional.ofNullable(mongoTemplate.findAndRemove(query, SignupOtp.class));
  }

  public void deleteByEmail(String email) {
    mongoTemplate.remove(byEmail(email), SignupOtp.class);
  }

  private static Query byEmail(String email) {
    return Query.query(Criteria.where("email").is(email));
  }
}
