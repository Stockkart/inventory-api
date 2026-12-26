package com.inventory.loyalty.service;

import com.inventory.loyalty.domain.model.LoyaltyMembership;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/** After 5 wrong emails for one member in 15 minutes, checks for that member stop for 15 minutes. */
@Component
public class EmailFailureGuard {

  static final int MAX_FAILURES = 5;
  static final int WINDOW_SECONDS = 900;

  @Autowired
  private MongoTemplate mongoTemplate;

  /**
   * Takes one of the 5 tries before an email is compared, atomically. The fifth starts the 15
   * minutes again, so a full window lasts 15 minutes from the last try, not the first.
   *
   * @return false when none is left
   */
  public boolean takeTry(String memberId, Instant now) {
    Instant windowStart = now.minusSeconds(WINDOW_SECONDS);
    // twice: of two requests opening a new window at once, the second finds it open
    for (int attempt = 0; attempt < 2; attempt++) {
      Query open = Query.query(Criteria.where("_id").is(memberId)
          .and("emailFailuresSince").gt(windowStart)
          .and("emailFailures").lt(MAX_FAILURES));
      LoyaltyMembership counted = mongoTemplate.findAndModify(open, new Update().inc("emailFailures", 1),
          FindAndModifyOptions.options().returnNew(true), LoyaltyMembership.class);
      if (counted != null) {
        if (counted.getEmailFailures() >= MAX_FAILURES) {
          mongoTemplate.updateFirst(byId(memberId), new Update().set("emailFailuresSince", now),
              LoyaltyMembership.class);
        }
        return true;
      }
      Query old = Query.query(Criteria.where("_id").is(memberId)
          .orOperator(Criteria.where("emailFailuresSince").is(null),
              Criteria.where("emailFailuresSince").lte(windowStart)));
      if (mongoTemplate.updateFirst(old, new Update().set("emailFailures", 1).set("emailFailuresSince", now),
          LoyaltyMembership.class).getMatchedCount() > 0) {
        return true;
      }
    }
    return false;
  }

  /** A right email costs nothing. */
  public void giveBack(String memberId) {
    Query counted = Query.query(Criteria.where("_id").is(memberId).and("emailFailures").gt(0));
    mongoTemplate.updateFirst(counted, new Update().inc("emailFailures", -1), LoyaltyMembership.class);
  }

  private static Query byId(String memberId) {
    return Query.query(Criteria.where("_id").is(memberId));
  }
}
