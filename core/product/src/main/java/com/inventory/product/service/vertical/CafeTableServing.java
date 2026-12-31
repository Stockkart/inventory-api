package com.inventory.product.service.vertical;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.validation.IdempotencyKeys;
import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeKotPunchDelta;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.rest.dto.response.CafeServedResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * The Served step of a table's party (cafe-dine-in-ux F3, F4): one press marks every kitchen
 * round of the party's shared bill (open, or paid: G1) and every phone order of theirs still in the kitchen; "Not
 * served yet" takes the last press back.
 *
 * <p>A counter round is a punch on the bill ({@link CafeKotPunch}); its served step is {@code
 * servedAt} on that punch. A phone order's round is punched on the bill too (key {@code qr-…}),
 * but its served step stays the order's {@code deliveredAt}, as the Delivered button writes it.
 * Every write is field-level, so a punch or a payment landing at the same time is not undone.
 */
@Service
public class CafeTableServing {

  /** The prefix of a phone order's punch key ({@code CafeQrCashierService#kot}). */
  static final String PHONE_ROUND = "qr-";

  private final CafeTableGroupRepository groups;
  private final CafeTableOrderRepository orders;
  private final MongoTemplate mongoTemplate;

  public CafeTableServing(
      CafeTableGroupRepository groups, CafeTableOrderRepository orders, MongoTemplate mongoTemplate) {
    this.groups = groups;
    this.orders = orders;
    this.mongoTemplate = mongoTemplate;
  }

  /** A counter round that sent food (not only cancellations) and is not served yet. */
  static boolean isInKitchen(CafeKotPunch punch) {
    return punch.getServedAt() == null
        && (punch.getIdempotencyKey() == null || !punch.getIdempotencyKey().startsWith(PHONE_ROUND))
        && punch.getDeltas() != null
        && punch.getDeltas().stream().map(CafeKotPunchDelta::getQuantity).anyMatch(q -> q != null && q > 0);
  }

  /** The bill's counter rounds still with the kitchen (A9's counts, F3). */
  static int roundsInKitchen(Purchase bill) {
    if (bill == null || bill.getCafeKotPunches() == null) {
      return 0;
    }
    return (int) bill.getCafeKotPunches().stream().filter(CafeTableServing::isInKitchen).count();
  }

  /**
   * Marks the party's food served. Nothing in the kitchen marks nothing and keeps the last press
   * for undo. A retry of the same key marks nothing again, even if a round was sent since.
   */
  public CafeServedResponse served(String shopId, String userId, String groupId, String idempotencyKey) {
    CafeTableService.requireShop(shopId);
    IdempotencyKeys.require(idempotencyKey);
    CafeTableGroup group = group(shopId, groupId);
    if (idempotencyKey.equals(group.getServedKey())) {
      return new CafeServedResponse(groupId, group.getServedAt(), 0, 0);
    }
    Instant now = Instant.now();
    List<Purchase> bills = sharedBills(shopId, groupId);
    List<CafeTableOrder> cooking =
        orders.findByGroupId(groupId).stream()
            .filter(o -> shopId.equals(o.getShopId()) && CafeTableBoard.isCooking(o, now))
            .toList();
    boolean any = !cooking.isEmpty() || bills.stream().anyMatch(b -> roundsInKitchen(b) > 0);
    if (!any) {
      return new CafeServedResponse(groupId, group.getServedAt(), 0, 0);
    }
    // Millisecond precision: the instant is matched again on undo, and Mongo keeps milliseconds.
    Instant at = now.truncatedTo(ChronoUnit.MILLIS);
    // The press is claimed first, so two attempts with one key cannot both mark.
    long claimed =
        mongoTemplate
            .updateFirst(
                Query.query(
                    Criteria.where("_id").is(groupId).and("shopId").is(shopId).and("servedKey").ne(idempotencyKey)),
                new Update().set("servedAt", at).set("servedKey", idempotencyKey),
                CafeTableGroup.class)
            .getModifiedCount();
    if (claimed == 0) {
      return new CafeServedResponse(groupId, group(shopId, groupId).getServedAt(), 0, 0);
    }
    int rounds = 0;
    for (Purchase bill : bills) {
      rounds += markRounds(shopId, bill, at, userId);
    }
    int delivered = 0;
    for (CafeTableOrder o : cooking) {
      // Field-level, as the Delivered button writes it; one already delivered is left alone.
      delivered +=
          (int)
              mongoTemplate
                  .updateFirst(
                      Query.query(
                          Criteria.where("_id").is(o.getId()).and("shopId").is(shopId).and("deliveredAt").is(null)),
                      new Update().set("deliveredAt", at),
                      CafeTableOrder.class)
                  .getModifiedCount();
    }
    return new CafeServedResponse(groupId, at, rounds, delivered);
  }

  /** "Not served yet": takes back the last press, rounds and phone orders alike. */
  public CafeServedResponse notServed(String shopId, String groupId, String idempotencyKey) {
    CafeTableService.requireShop(shopId);
    IdempotencyKeys.require(idempotencyKey);
    CafeTableGroup group = group(shopId, groupId);
    if (idempotencyKey.equals(group.getUnservedKey())) {
      return new CafeServedResponse(groupId, group.getServedAt(), 0, 0);
    }
    Instant at = group.getServedAt();
    if (at == null) {
      throw new ValidationException("Nothing was marked served to take back.");
    }
    long claimed =
        mongoTemplate
            .updateFirst(
                Query.query(Criteria.where("_id").is(groupId).and("shopId").is(shopId).and("servedAt").is(at)),
                new Update().unset("servedAt").set("unservedKey", idempotencyKey),
                CafeTableGroup.class)
            .getModifiedCount();
    if (claimed == 0) {
      CafeTableGroup now = group(shopId, groupId);
      if (idempotencyKey.equals(now.getUnservedKey())) {
        return new CafeServedResponse(groupId, now.getServedAt(), 0, 0);
      }
      throw new ValidationException("This table changed. Look at it again.");
    }
    int rounds = 0;
    for (Purchase bill : sharedBills(shopId, groupId)) {
      rounds += unmarkRounds(shopId, bill, at);
    }
    int orders =
        (int)
            mongoTemplate
                .updateMulti(
                    Query.query(Criteria.where("groupId").is(groupId).and("shopId").is(shopId).and("deliveredAt").is(at)),
                    new Update().unset("deliveredAt"),
                    CafeTableOrder.class)
                .getModifiedCount();
    return new CafeServedResponse(groupId, null, rounds, orders);
  }

  private CafeTableGroup group(String shopId, String groupId) {
    return groups
        .findByIdAndShopId(groupId, shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Table session", "id", groupId));
  }

  /**
   * The party's shared bills, paid ones too: a paid table keeps its guests until Served
   * (cafe-dine-in-ux G1), so Served and its undo also mark the rounds of a completed bill. A paid
   * order's own bill is not one of them.
   */
  private List<Purchase> sharedBills(String shopId, String groupId) {
    return mongoTemplate.find(
        Query.query(
            Criteria.where("shopId").is(shopId)
                .and("cafeTableGroupId").is(groupId)
                .and("cafeTableOrderId").is(null)
                .and("status").in(PurchaseStatus.CREATED, PurchaseStatus.PENDING, PurchaseStatus.COMPLETED)),
        Purchase.class);
  }

  /**
   * Punches are only ever appended, so a punch's place in the list is fixed; each write still
   * checks the punch id there, and that it is unserved.
   */
  private int markRounds(String shopId, Purchase bill, Instant at, String userId) {
    int marked = 0;
    List<CafeKotPunch> punches = punches(bill);
    for (int i = 0; i < punches.size(); i++) {
      CafeKotPunch p = punches.get(i);
      if (!isInKitchen(p)) {
        continue;
      }
      String slot = "cafeKotPunches." + i;
      marked +=
          (int)
              mongoTemplate
                  .updateFirst(
                      Query.query(
                          Criteria.where("_id").is(bill.getId())
                              .and("shopId").is(shopId)
                              .and(slot + ".punchId").is(p.getPunchId())
                              .and(slot + ".servedAt").is(null)),
                      new Update().set(slot + ".servedAt", at).set(slot + ".servedBy", userId),
                      Purchase.class)
                  .getModifiedCount();
    }
    return marked;
  }

  private int unmarkRounds(String shopId, Purchase bill, Instant at) {
    int unmarked = 0;
    List<CafeKotPunch> punches = punches(bill);
    for (int i = 0; i < punches.size(); i++) {
      CafeKotPunch p = punches.get(i);
      if (p.getServedAt() == null || !Objects.equals(p.getServedAt(), at)) {
        continue;
      }
      String slot = "cafeKotPunches." + i;
      unmarked +=
          (int)
              mongoTemplate
                  .updateFirst(
                      Query.query(
                          Criteria.where("_id").is(bill.getId())
                              .and("shopId").is(shopId)
                              .and(slot + ".punchId").is(p.getPunchId())
                              .and(slot + ".servedAt").is(at)),
                      new Update().unset(slot + ".servedAt").unset(slot + ".servedBy"),
                      Purchase.class)
                  .getModifiedCount();
    }
    return unmarked;
  }

  private static List<CafeKotPunch> punches(Purchase bill) {
    return bill.getCafeKotPunches() == null ? List.of() : new ArrayList<>(bill.getCafeKotPunches());
  }
}
