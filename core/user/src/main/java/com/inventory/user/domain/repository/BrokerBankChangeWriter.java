package com.inventory.user.domain.repository;

import com.inventory.user.domain.model.BrokerBankChange;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/** Decides a bank change only while it is still pending, so of two admins only one wins. */
@Component
public class BrokerBankChangeWriter {

  @Autowired
  private MongoTemplate mongoTemplate;

  /** @return false when the change was already decided (or does not exist) */
  public boolean decide(String changeId, String status, String rejectReason, String adminId, Instant now) {
    Update update = new Update().set("status", status).set("decidedAt", now).set("decidedByAdminId", adminId);
    if (rejectReason != null) {
      update.set("rejectReason", rejectReason);
    }
    return mongoTemplate.updateFirst(
        new Query(Criteria.where("_id").is(changeId).and("status").is(BrokerBankChange.PENDING)),
        update, BrokerBankChange.class).getModifiedCount() == 1;
  }
}
