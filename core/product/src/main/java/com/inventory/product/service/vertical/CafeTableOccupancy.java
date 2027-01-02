package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;

/** The one rule for when a cafe table is taken: the grid, the setting and table delete all ask here. */
@Component
public class CafeTableOccupancy {

  /** How far back a sent order with no bill still counts; the queue's window. */
  private static final Duration STALLED = Duration.ofDays(2);

  private static final Set<PurchaseStatus> UNSETTLED =
      Set.of(PurchaseStatus.CREATED, PurchaseStatus.PENDING);

  /** One party at a table; {@code bill} is its shared bill, null before there is one. */
  public record Session(CafeTableGroup group, Purchase bill, List<CafeTableOrder> orders) {}

  private final CafeTableGroupRepository groups;
  private final CafeTableOrderRepository orders;
  private final PurchaseRepository purchases;

  public CafeTableOccupancy(
      CafeTableGroupRepository groups,
      CafeTableOrderRepository orders,
      PurchaseRepository purchases) {
    this.groups = groups;
    this.orders = orders;
    this.purchases = purchases;
  }

  /**
   * The stored group status is not enough: groups settled long ago can still read OPEN. So does a
   * session the earlier version (#454) kept open after paying, with the bill let go ({@code
   * purchaseId} null, {@code settledAt} set): it is over for ordering too, and holds its table only
   * as paid and not served (cafe-dine-in-ux I3).
   */
  public static boolean hasEnded(CafeTableGroup group, Purchase bill) {
    return group.getStatus() == CafeTableGroupStatus.CLOSED
        || isLegacySettled(group)
        || (bill != null
            && (bill.getStatus() == PurchaseStatus.COMPLETED
                || bill.getStatus() == PurchaseStatus.CANCELLED));
  }

  /** Not yet sent, and either inside its time window or with money on it. */
  public static boolean isWaiting(CafeTableOrder o, Instant now) {
    if (!CafeTableOrderStatus.OPEN.contains(o.getStatus())) {
      return false;
    }
    if (CafeQrOrderService.paidOf(o).signum() > 0
        || (!o.getPayments().isEmpty() && isAfter(o.getCreatedAt(), dayStart(now).minusNanos(1)))) {
      return true;
    }
    return switch (o.getStatus()) {
      case AWAITING_PAYMENT -> isAfter(o.getCreatedAt(), now.minus(CafeHoldPolicy.UNPAID));
      case CUSTOMER_SAYS_PAID -> isAfter(o.getPaidClaimedAt(), now.minus(CafeHoldPolicy.PAID_CLAIMED));
      case READY -> isAfter(o.getCreatedAt(), now.minus(CafeHoldPolicy.PAY_LAST_UNTOUCHED));
      default -> false;
    };
  }

  /** The time rules of {@link #isWaiting} as a query, for counting without loading the orders. */
  static Criteria stillCounting(Instant now) {
    return new Criteria()
        .orOperator(
            Criteria.where("status").is(CafeTableOrderStatus.AWAITING_PAYMENT)
                .and("createdAt").gt(now.minus(CafeHoldPolicy.UNPAID)),
            Criteria.where("status").is(CafeTableOrderStatus.CUSTOMER_SAYS_PAID)
                .and("paidClaimedAt").gt(now.minus(CafeHoldPolicy.PAID_CLAIMED)),
            Criteria.where("status").is(CafeTableOrderStatus.READY)
                .and("createdAt").gt(now.minus(CafeHoldPolicy.PAY_LAST_UNTOUCHED)),
            Criteria.where("status")
                .in(CafeTableOrderStatus.AWAITING_PAYMENT, CafeTableOrderStatus.CUSTOMER_SAYS_PAID, CafeTableOrderStatus.READY)
                .and("payments.0").exists(true)
                .and("createdAt").gte(dayStart(now)));
  }

  /** Sent with no bill: the kitchen may have the ticket while the food is on no bill. */
  public static boolean isStalled(CafeTableOrder o, Instant now) {
    return o.getStatus() == CafeTableOrderStatus.SENT
        && o.getPurchaseId() == null
        && isAfter(o.getCreatedAt(), now.minus(STALLED));
  }

  /**
   * Paid in full and sent today: the guests keep the table, served or not, until Free table or the
   * end of the shop's day (owner, 1 Jan 2027: "always give free table option").
   */
  public static boolean isPaidHolding(CafeTableOrder o, Instant now) {
    return o.getStatus() == CafeTableOrderStatus.SENT
        && o.isPaidInFull()
        && isAfter(o.getCreatedAt(), dayStart(now).minusNanos(1));
  }

  /**
   * A record the earlier version (#454) kept per Print KOT press ({@code counter: true}). It is not a
   * guest's order: its food is the bill's kitchen round, whose served step is the round's own
   * ({@link CafeTableServing}). The board, Served and the kitchen lists leave it out, and it never
   * holds a table by itself (it is neither waiting, stalled nor paid), so it never shows as a phone
   * order and never counts food or money twice. Only its Delivered mark is still read: a round
   * whose record was delivered (or taken back) under the earlier version counts as served
   * ({@link CafeTableServing#servedEarlier}), so a table that version freed stays free
   * (cafe-dine-in-ux I3). Nothing writes it any more.
   */
  public static boolean isCounterRecord(CafeTableOrder o) {
    return o.isCounter();
  }

  /** A session the earlier version kept open after paying, without its bill (see {@link #hasEnded}). */
  static boolean isLegacySettled(CafeTableGroup group) {
    return group.getSettledAt() != null && group.getPurchaseId() == null;
  }

  public static boolean holds(Session s, Instant now) {
    Purchase bill = s.bill();
    // An unpaid bill is never hidden, whatever its age or its session's status.
    if (bill != null && UNSETTLED.contains(bill.getStatus()) && hasItems(bill)) {
      return true;
    }
    if (isPaidHeld(s, now)) {
      return true;
    }
    return !hasEnded(s.group(), bill) && s.orders().stream().anyMatch(o -> counts(o, now));
  }

  /**
   * Paid, and food is still out (cafe-dine-in-ux G1, G4): the shared bill was completed today while a
   * counter round on it is not marked served or a phone order of the party is not delivered. The
   * guests are still eating, so the table stays theirs until Served, Free table or the end of the
   * shop's day (G3: read here, no job). A bill that sent nothing to the
   * kitchen has nothing to serve and frees on pay (G5). The session is still over for ordering:
   * {@link #hasEnded} stays true for it.
   */
  public static boolean isPaidNotServed(Session s, Instant now) {
    Purchase bill = s.bill();
    return bill != null
        && bill.getStatus() == PurchaseStatus.COMPLETED
        && !isFreedByHand(s.group())
        && isAfter(bill.getSoldAt(), dayStart(now).minusNanos(1))
        && (CafeTableServing.roundsInKitchen(bill, s.orders()) > 0
            || s.orders().stream()
                .anyMatch(
                    o ->
                        !isCounterRecord(o)
                            && o.getStatus() == CafeTableOrderStatus.SENT
                            && o.getDeliveredAt() == null));
  }

  /**
   * Paid today and not freed by hand: the party keeps the table, served or not, until Free table or
   * the end of the shop's day. Served no longer frees a table on its own (owner, 1 Jan 2027: "always
   * give free table option"); the session is still over for ordering ({@link #hasEnded}).
   */
  public static boolean isPaidHeld(Session s, Instant now) {
    Purchase bill = s.bill();
    return bill != null
        && bill.getStatus() == PurchaseStatus.COMPLETED
        && !isFreedByHand(s.group())
        && isAfter(bill.getSoldAt(), dayStart(now).minusNanos(1));
  }

  /**
   * Closed by anything but its own payment: Free table, a merge, a cancelled bill. Paying closes the
   * session too ({@code CafeTableSessionEnd#SETTLED}), and that alone does not free a table whose
   * food is still out.
   */
  static boolean isFreedByHand(CafeTableGroup group) {
    return group.getStatus() == CafeTableGroupStatus.CLOSED
        && !CafeTableSessionEnd.SETTLED.equals(group.getClosedReason());
  }

  private static boolean counts(CafeTableOrder o, Instant now) {
    return isWaiting(o, now) || isStalled(o, now) || isPaidHolding(o, now);
  }

  public List<Session> holding(String shopId, String tableId) {
    return holdingByTable(shopId).getOrDefault(tableId, List.of());
  }

  /** The sessions that hold each table, oldest first; a free table has no entry. */
  public Map<String, List<Session>> holdingByTable(String shopId) {
    Instant now = Instant.now();

    // One read for both: the open bills, and today's paid ones that may still have food out (G1).
    Map<String, Purchase> openBills = new HashMap<>();
    for (Purchase bill : purchases.findCafeTableBillsHolding(shopId, dayStart(now))) {
      if (bill.getCafeTableOrderId() == null) {
        openBills.merge(
            bill.getCafeTableGroupId(), bill, (a, b) -> rank(a) >= rank(b) ? a : b);
      }
    }

    List<CafeTableOrder> recent =
        new ArrayList<>(orders.findByShopIdAndStatusInOrderByCreatedAtAsc(shopId, CafeTableOrderStatus.OPEN));
    recent.addAll(
        orders.findByShopIdAndStatusAndCreatedAtAfter(shopId, CafeTableOrderStatus.SENT, now.minus(STALLED)));
    Map<String, List<CafeTableOrder>> byGroup =
        recent.stream().collect(Collectors.groupingBy(CafeTableOrder::getGroupId));

    Set<String> groupIds = new HashSet<>(openBills.keySet());
    // Expired unpaid orders stay OPEN forever; reading their groups would grow with history.
    byGroup.forEach((id, list) -> {
      if (list.stream().anyMatch(o -> counts(o, now))) {
        groupIds.add(id);
      }
    });
    if (groupIds.isEmpty()) {
      return Map.of();
    }
    List<CafeTableGroup> found = new ArrayList<>();
    groups.findAllById(groupIds).forEach(g -> {
      if (shopId.equals(g.getShopId()) && g.getTableId() != null) {
        found.add(g);
      }
    });

    Map<String, Purchase> billsById =
        openBills.values().stream().collect(Collectors.toMap(Purchase::getId, b -> b));
    List<String> missing =
        found.stream()
            .map(CafeTableGroup::getPurchaseId)
            .filter(id -> id != null && !billsById.containsKey(id))
            .toList();
    if (!missing.isEmpty()) {
      purchases.findAllById(missing).forEach(b -> {
        if (shopId.equals(b.getShopId())) {
          billsById.put(b.getId(), b);
        }
      });
    }

    return found.stream()
        .map(g -> new Session(g, sharedBill(g, openBills, billsById), byGroup.getOrDefault(g.getId(), List.of())))
        .filter(s -> holds(s, now))
        .sorted(Comparator.comparing(s -> s.group().getCreatedAt(), Comparator.nullsLast(Comparator.naturalOrder())))
        .collect(Collectors.groupingBy(s -> s.group().getTableId()));
  }

  /** Which of a party's bills is its shared one: an open one with items, a paid one, an empty open one. */
  private static int rank(Purchase bill) {
    if (UNSETTLED.contains(bill.getStatus())) {
      return hasItems(bill) ? 2 : 0;
    }
    return 1;
  }

  /** An open bill with items wins; else the one the group names; else an empty open one. */
  private static Purchase sharedBill(
      CafeTableGroup group, Map<String, Purchase> openBills, Map<String, Purchase> billsById) {
    Purchase open = openBills.get(group.getId());
    if (open != null && hasItems(open)) {
      return open;
    }
    Purchase named = group.getPurchaseId() == null ? null : billsById.get(group.getPurchaseId());
    return named != null ? named : open;
  }

  static boolean hasItems(Purchase bill) {
    return bill.getItems() != null && !bill.getItems().isEmpty();
  }

  private static boolean isAfter(Instant at, Instant bound) {
    return at != null && at.isAfter(bound);
  }

  static Instant dayStart(Instant now) {
    return LocalDate.ofInstant(now, CafeHoldPolicy.BUSINESS_ZONE)
        .atStartOfDay(CafeHoldPolicy.BUSINESS_ZONE)
        .toInstant();
  }
}
