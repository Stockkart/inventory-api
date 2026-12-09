package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.BrokerWithdrawal;
import com.inventory.plan.domain.model.BrokerWithdrawalStatus;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/** Conditional decisions on {@code broker_withdrawals}: only an OPEN request can be decided, once. */
@Component
public class BrokerWithdrawalWriter {

  @Autowired
  private MongoTemplate mongoTemplate;

  /** The request as decided, or null when it does not exist or was already decided. */
  public BrokerWithdrawal markPaid(String id, String utr, String adminId, Instant now) {
    return decide(id, new Update().set("status", BrokerWithdrawalStatus.PAID).set("utr", utr)
        .set("decidedAt", now).set("decidedByAdminId", adminId));
  }

  public BrokerWithdrawal markRejected(String id, String reason, String adminId, Instant now) {
    return decide(id, new Update().set("status", BrokerWithdrawalStatus.REJECTED).set("rejectReason", reason)
        .set("decidedAt", now).set("decidedByAdminId", adminId));
  }

  private BrokerWithdrawal decide(String id, Update update) {
    return mongoTemplate.findAndModify(
        new Query(Criteria.where("_id").is(id).and("status").is(BrokerWithdrawalStatus.OPEN)),
        update, FindAndModifyOptions.options().returnNew(true), BrokerWithdrawal.class);
  }
}
