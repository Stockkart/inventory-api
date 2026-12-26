package com.inventory.loyalty.service;

import com.inventory.loyalty.domain.model.CounterCode;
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

/** Counter codes and their daily send counts. Every step that limits guessing is one atomic write. */
@Component
public class CounterCodeStore {

  static final String SENDS_COLLECTION = "loyalty_code_sends";
  static final int MAX_TRIES = 5;
  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

  @Autowired
  private MongoTemplate mongoTemplate;

  /**
   * Takes one of {@code max} sends for {@code key} on this IST day.
   *
   * @return false when they are used up (the upsert then hits the existing {@code _id})
   */
  public boolean takeSend(String key, int max, LocalDate day) {
    Query query = Query.query(Criteria.where("_id").is(key + "|" + day).and("count").lt(max));
    Update update = new Update()
        .inc("count", 1)
        .setOnInsert("expiresAt", day.plusDays(2).atStartOfDay(IST).toInstant());
    try {
      return mongoTemplate.findAndModify(query, update, FindAndModifyOptions.options().upsert(true).returnNew(true),
          Document.class, SENDS_COLLECTION) != null;
    } catch (DuplicateKeyException e) {
      return false;
    }
  }

  /** Gives back a send that was taken but not used. */
  public void refundSend(String key, LocalDate day) {
    mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(key + "|" + day)),
        new Update().inc("count", -1), SENDS_COLLECTION);
  }

  /** Replaces the code for this id; the new code has all its tries. */
  public void save(CounterCode code) {
    mongoTemplate.save(code);
  }

  public Optional<CounterCode> find(String id) {
    return Optional.ofNullable(mongoTemplate.findById(id, CounterCode.class));
  }

  /** Spends one try before the code is compared; empty when none is left or the code expired. */
  public Optional<CounterCode> takeTry(String id, Instant now) {
    Query query = Query.query(Criteria.where("_id").is(id)
        .and("attempts").lt(MAX_TRIES)
        .and("expiresAt").gt(now));
    return Optional.ofNullable(mongoTemplate.findAndModify(query, new Update().inc("attempts", 1),
        FindAndModifyOptions.options().returnNew(true), CounterCode.class));
  }

  /** Removes the record only if it still holds this code: of two parallel right answers one wins. */
  public Optional<CounterCode> claim(String id, String otpHash) {
    Query query = Query.query(Criteria.where("_id").is(id).and("otpHash").is(otpHash));
    return Optional.ofNullable(mongoTemplate.findAndRemove(query, CounterCode.class));
  }
}
