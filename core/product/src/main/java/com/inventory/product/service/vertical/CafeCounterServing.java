package com.inventory.product.service.vertical;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.rest.dto.response.CafeCounterWaitingResponse;
import com.inventory.product.rest.dto.response.CafeServedResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * The counter's paid tokens that are still waiting for their food (cafe-dine-in-ux I8).
 *
 * <p>A counter bill has no table session, so paying it took it off the open bills at once, food
 * or not. Its kitchen rounds keep their {@code servedAt} as a table's do ({@link CafeTableServing}),
 * so "waiting" is: paid today, no table, a round with food not marked served. Served marks every
 * such round of the bill; "Not served yet" takes back that press. Every write is field-level.
 */
@Service
public class CafeCounterServing {

  private final MongoTemplate mongoTemplate;

  public CafeCounterServing(MongoTemplate mongoTemplate) {
    this.mongoTemplate = mongoTemplate;
  }

  /** Today's paid counter bills with food still in the kitchen, oldest payment first. */
  public List<CafeCounterWaitingResponse> waiting(String shopId, Instant now) {
    CafeTableService.requireShop(shopId);
    List<Purchase> bills =
        mongoTemplate.find(
            Query.query(
                Criteria.where("shopId").is(shopId)
                    .and("cafeTableGroupId").is(null)
                    .and("status").is(PurchaseStatus.COMPLETED)
                    .and("soldAt").gte(CafeTableOccupancy.dayStart(now))
                    .and("cafeKotPunches").elemMatch(Criteria.where("servedAt").is(null))),
            Purchase.class);
    return bills.stream()
        .filter(b -> CafeTableServing.roundsInKitchen(b) > 0)
        .sorted(Comparator.comparing(Purchase::getSoldAt, Comparator.nullsLast(Comparator.naturalOrder())))
        .map(CafeCounterServing::view)
        .toList();
  }

  /** Marks the bill's food served; nothing with the kitchen marks nothing. */
  public CafeServedResponse served(String shopId, String userId, String purchaseId) {
    CafeTableService.requireShop(shopId);
    Purchase bill = counterBill(shopId, purchaseId);
    Instant at = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    int marked = 0;
    List<CafeKotPunch> punches = punches(bill);
    for (int i = 0; i < punches.size(); i++) {
      CafeKotPunch p = punches.get(i);
      if (!CafeTableServing.isInKitchen(p)) {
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
    return new CafeServedResponse(null, marked > 0 ? at : null, marked, 0);
  }

  /** "Not served yet": takes back the bill's last Served press. */
  public CafeServedResponse notServed(String shopId, String purchaseId) {
    CafeTableService.requireShop(shopId);
    Purchase bill = counterBill(shopId, purchaseId);
    List<CafeKotPunch> punches = punches(bill);
    Instant last =
        punches.stream().map(CafeKotPunch::getServedAt).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    if (last == null) {
      throw new ValidationException("Nothing was marked served to take back.");
    }
    int unmarked = 0;
    for (int i = 0; i < punches.size(); i++) {
      if (!last.equals(punches.get(i).getServedAt())) {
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
                              .and(slot + ".punchId").is(punches.get(i).getPunchId())
                              .and(slot + ".servedAt").is(last)),
                      new Update().unset(slot + ".servedAt").unset(slot + ".servedBy"),
                      Purchase.class)
                  .getModifiedCount();
    }
    return new CafeServedResponse(null, null, unmarked, 0);
  }

  /** A counter bill of this shop; another shop's reads as not found. A table's has its own Served. */
  private Purchase counterBill(String shopId, String purchaseId) {
    Purchase bill =
        mongoTemplate.findOne(
            Query.query(Criteria.where("_id").is(purchaseId).and("shopId").is(shopId)), Purchase.class);
    if (bill == null) {
      throw new ResourceNotFoundException("Purchase", "id", purchaseId);
    }
    if (bill.getCafeTableGroupId() != null) {
      throw new ValidationException("This bill is a table's. Mark it served on Dine In.");
    }
    return bill;
  }

  static CafeCounterWaitingResponse view(Purchase bill) {
    int items = 0;
    for (PurchaseItem item : bill.getItems() == null ? List.<PurchaseItem>of() : bill.getItems()) {
      items += item.getQuantity() == null ? 0 : item.getQuantity().intValue();
    }
    boolean takeAway = punches(bill).stream().anyMatch(p -> p.getOrderType() == CafeOrderType.TAKE_AWAY);
    return new CafeCounterWaitingResponse(
        bill.getId(),
        bill.getTokenNo(),
        bill.getCustomerName(),
        bill.getGrandTotal() == null ? BigDecimal.ZERO : bill.getGrandTotal(),
        bill.getPaymentMethod(),
        bill.getSoldAt(),
        items,
        takeAway);
  }

  private static List<CafeKotPunch> punches(Purchase bill) {
    return bill.getCafeKotPunches() == null ? List.of() : new ArrayList<>(bill.getCafeKotPunches());
  }
}
