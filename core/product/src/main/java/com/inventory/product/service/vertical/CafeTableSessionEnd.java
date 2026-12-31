package com.inventory.product.service.vertical;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.shopvoucher.api.ShopVouchers;
import java.time.Instant;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/**
 * Ends a table's session when its shared bill is settled or cancelled. Any other bill, an order's
 * own one included, ends nothing. Paying closes the session ({@link #SETTLED}) even while its food
 * is out: the party keeps the table by {@link CafeTableOccupancy#isPaidNotServed} until Served (cafe-dine-in-ux G1).
 * A cancelled bill leaves a session whose prepaid phone order is still cooking open, without the bill.
 *
 * <p>The settled bill by itself already ends the session ({@link CafeTableOccupancy#hasEnded});
 * {@link #end} only tidies up after it, so it may fail or run twice.
 */
@Slf4j
@Component
public class CafeTableSessionEnd {

  public static final String SETTLED = "SETTLED";
  public static final String CANCELLED = "CANCELLED";

  private final CafeTableOrderRepository orders;
  private final MongoTemplate mongoTemplate;
  private final CafeTableClaim claim;
  private final CafeTablePrepaid prepaid;
  private final CafeStockHoldService holds;
  private final ShopVouchers vouchers;

  public CafeTableSessionEnd(
      CafeTableOrderRepository orders,
      MongoTemplate mongoTemplate,
      CafeTableClaim claim,
      CafeTablePrepaid prepaid,
      CafeStockHoldService holds,
      ShopVouchers vouchers) {
    this.orders = orders;
    this.mongoTemplate = mongoTemplate;
    this.claim = claim;
    this.prepaid = prepaid;
    this.holds = holds;
    this.vouchers = vouchers;
  }

  /** Before settling: refuses while an order would be left behind. */
  public void assertCanEnd(Purchase bill) {
    if (!isSharedTableBill(bill)) {
      return;
    }
    Instant now = Instant.now();
    List<CafeTableOrder> list = orders.findByGroupId(bill.getCafeTableGroupId());
    for (CafeTableOrder o : list) {
      if (CafeTableOccupancy.isStalled(o, now)) {
        throw new ValidationException(
            "Order #" + o.getOrderNo() + " did not finish sending. Retry it or reject it first.");
      }
    }
    long waiting = list.stream().filter(o -> CafeTableOccupancy.isWaiting(o, now)).count();
    if (waiting > 0) {
      throw new ValidationException(
          waiting == 1
              ? "1 order is waiting at this table. Send or reject it first."
              : waiting + " orders are waiting at this table. Send or reject them first.");
    }
  }

  /** Before cancelling: as {@link #assertCanEnd}, and the bill may carry no money a guest paid. */
  public void assertCanCancel(Purchase bill) {
    assertCanEnd(bill);
    if (isSharedTableBill(bill) && prepaid.forBill(bill).total().signum() > 0) {
      throw new ValidationException("Hand back the guest's payment first.");
    }
  }

  /** Never throws. Run it with {@code MongoTx.afterCommit}: a failed write must not abort the sale. */
  public void end(Purchase bill, String reason, String userId) {
    if (!isSharedTableBill(bill)) {
      return;
    }
    try {
      if (CANCELLED.equals(reason) && staysForPaidFood(bill)) {
        return;
      }
      // Not a session that has gone on to another bill; null is a bill never linked to its session.
      CafeTableGroup group =
          mongoTemplate.findAndModify(
              Query.query(
                  Criteria.where("_id").is(bill.getCafeTableGroupId())
                      .and("purchaseId").in(bill.getId(), null)),
              new Update().set("status", CafeTableGroupStatus.CLOSED).set("closedReason", reason),
              CafeTableGroup.class);
      if (group == null) {
        return;
      }
      claim.release(group.getTableId(), group.getId());
      for (CafeTableOrder o : orders.findByGroupId(group.getId())) {
        try {
          rejectUnpaid(o, userId);
        } catch (RuntimeException e) {
          log.warn("Could not reject order {} of ended group {}", o.getId(), group.getId(), e);
        }
      }
    } catch (RuntimeException e) {
      log.warn("Could not tidy up after bill {} ended group {}", bill.getId(), bill.getCafeTableGroupId(), e);
    }
  }

  /** A cancelled bill takes nothing from food paid on another one, which still holds the table. */
  private boolean staysForPaidFood(Purchase bill) {
    Instant now = Instant.now();
    return orders.findByGroupId(bill.getCafeTableGroupId()).stream()
            .anyMatch(o -> CafeTableOccupancy.isPaidHolding(o, now))
        && letGoOfBill(bill);
  }

  /** The session goes on without the bill. False when it was closed or has gone on to another bill. */
  private boolean letGoOfBill(Purchase bill) {
    return mongoTemplate
            .updateFirst(
                Query.query(
                    Criteria.where("_id").is(bill.getCafeTableGroupId())
                        .and("status").is(CafeTableGroupStatus.OPEN)
                        .and("purchaseId").in(bill.getId(), null)),
                new Update().unset("purchaseId"),
                CafeTableGroup.class)
            .getMatchedCount()
        == 1;
  }

  /** Rejects an order that is still open and has no money on it; any other is left alone. */
  void rejectUnpaid(CafeTableOrder order, String userId) {
    if (CafeTableOrderStatus.OPEN.contains(order.getStatus())
        && CafeQrOrderService.paidOf(order).signum() == 0) {
      reject(order, userId);
    }
  }

  /** Rejects an order not yet sent, and gives back its stock and voucher. */
  void reject(CafeTableOrder order, String userId) {
    Instant now = Instant.now();
    order.setStatus(CafeTableOrderStatus.REJECTED);
    order.setRejectReason("Session closed");
    order.setRejectedBy(userId);
    order.setRejectedAt(now);
    order.setUpdatedAt(now);
    try {
      orders.save(order);
    } catch (OptimisticLockingFailureException e) {
      // The cashier or guest touched it a moment ago; the screen shows it again and the cashier rejects it.
      log.warn("Order {} changed while closing group {}", order.getId(), order.getGroupId());
      return;
    }
    for (String lot : CafeQrOrderService.heldLots(order)) {
      holds.release(order.getShopId(), lot, order.getId());
    }
    if (order.getVoucher() != null) {
      vouchers.release(order.getId());
    }
  }

  private static boolean isSharedTableBill(Purchase bill) {
    return bill.getCafeTableGroupId() != null && bill.getCafeTableOrderId() == null;
  }
}
