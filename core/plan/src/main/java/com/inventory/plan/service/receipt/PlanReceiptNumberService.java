package com.inventory.plan.service.receipt;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanReceiptSequence;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Gives a paid plan order its receipt number, {@code SKR/<financial year>/<6-digit sequence>}. The
 * counter is one document per Indian financial year; the number is then stored on the order once
 * and never changes, so every download shows the same number.
 */
@Service
public class PlanReceiptNumberService {

  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
  private static final String PREFIX = "SKR";
  private static final int PAD = 6;

  @Autowired
  private MongoTemplate mongoTemplate;

  @Autowired
  private PlanPaymentOrderRepository planPaymentOrderRepository;

  /** Indian financial year (April to March, IST) containing {@code at}, e.g. {@code 2026-27}. */
  public static String financialYear(Instant at) {
    LocalDate date = at.atZone(IST).toLocalDate();
    int start = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
    return start + "-" + String.format("%02d", (start + 1) % 100);
  }

  public static String format(String financialYear, long seq) {
    return PREFIX + "/" + financialYear + "/" + String.format("%0" + PAD + "d", seq);
  }

  /**
   * The order's receipt number: the one it already has, else the next in its financial year, set
   * with a conditional update so two callers can never give one order two numbers. The caller that
   * loses that race returns the stored number (its own counter value is skipped).
   */
  public String assignIfMissing(PlanPaymentOrder order) {
    if (order.getReceiptNumber() != null) {
      return order.getReceiptNumber();
    }
    if (order.getPaidAt() == null) {
      throw new BaseException(ErrorCode.RECEIPT_NOT_AVAILABLE, ErrorCode.RECEIPT_NOT_AVAILABLE.getMessage());
    }
    String financialYear = financialYear(order.getPaidAt());
    PlanReceiptSequence sequence = mongoTemplate.findAndModify(
        new Query(Criteria.where("_id").is(financialYear)),
        new Update().inc("seq", 1),
        FindAndModifyOptions.options().upsert(true).returnNew(true),
        PlanReceiptSequence.class);
    if (sequence == null) {
      // never guess a number: a wrong guess would hand out a duplicate
      throw new IllegalStateException("Receipt counter returned nothing for " + financialYear);
    }
    String number = format(financialYear, sequence.getSeq());

    PlanPaymentOrder updated = mongoTemplate.findAndModify(
        new Query(Criteria.where("_id").is(order.getId()).and("receiptNumber").is(null)),
        new Update().set("receiptNumber", number),
        FindAndModifyOptions.options().returnNew(true),
        PlanPaymentOrder.class);
    if (updated != null) {
      order.setReceiptNumber(number);
      return number;
    }
    String stored = planPaymentOrderRepository.findById(order.getId())
        .map(PlanPaymentOrder::getReceiptNumber)
        .orElseThrow(() -> new BaseException(ErrorCode.RECEIPT_NOT_AVAILABLE,
            ErrorCode.RECEIPT_NOT_AVAILABLE.getMessage()));
    order.setReceiptNumber(stored);
    return stored;
  }
}
