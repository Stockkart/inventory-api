package com.inventory.loyalty.service;

import com.inventory.loyalty.domain.model.LoyaltyMembership;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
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

  public boolean blocked(LoyaltyMembership member, Instant now) {
    return member.getEmailFailures() >= MAX_FAILURES && inWindow(member.getEmailFailuresSince(), now);
  }

  /** Counts a wrong email; a window older than 15 minutes starts again at one. */
  public void failed(String memberId, Instant now) {
    Query current = Query.query(Criteria.where("_id").is(memberId)
        .and("emailFailuresSince").gt(now.minusSeconds(WINDOW_SECONDS)));
    if (mongoTemplate.updateFirst(current, new Update().inc("emailFailures", 1), LoyaltyMembership.class)
        .getMatchedCount() == 0) {
      mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(memberId)),
          new Update().set("emailFailures", 1).set("emailFailuresSince", now), LoyaltyMembership.class);
    }
  }

  private static boolean inWindow(Instant since, Instant now) {
    return since != null && now.isBefore(since.plusSeconds(WINDOW_SECONDS));
  }
}
