package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.rest.dto.response.CafeTableBoardResponse;
import com.inventory.product.rest.dto.response.CafeTableBoardResponse.Table;
import com.inventory.product.service.vertical.CafeTableOccupancy.Session;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * The Dine In grid. Every open screen polls it, so the number of reads is fixed: nothing here reads
 * per table, session or order. Pricing an order reads nothing.
 */
@Service
public class CafeTableBoard {

  /** How long a sent order stays on the Cooking tab; the kitchen list's window. */
  private static final Duration COOKING = Duration.ofDays(1);

  private final CafeTableRepository tables;
  private final CafeQrSettingsRepository settings;
  private final CafeTableOrderRepository orders;
  private final CafeTableOccupancy occupancy;
  private final CafeQrOrderService orderService;

  public CafeTableBoard(
      CafeTableRepository tables,
      CafeQrSettingsRepository settings,
      CafeTableOrderRepository orders,
      CafeTableOccupancy occupancy,
      CafeQrOrderService orderService) {
    this.tables = tables;
    this.settings = settings;
    this.orders = orders;
    this.occupancy = occupancy;
    this.orderService = orderService;
  }

  public CafeTableBoardResponse board(String shopId) {
    CafeTableService.requireShop(shopId);
    Map<String, List<Session>> holding = occupancy.holdingByTable(shopId);
    List<String> groupIds =
        holding.values().stream().flatMap(Collection::stream).map(s -> s.group().getId()).toList();
    // Again, in full: occupancy reads recent orders only, and an older bill's prepaid money counts too.
    Map<String, List<CafeTableOrder>> byGroup =
        groupIds.isEmpty()
            ? Map.of()
            : orders.findByGroupIdIn(groupIds).stream()
                .collect(Collectors.groupingBy(CafeTableOrder::getGroupId));
    Instant now = Instant.now();
    return new CafeTableBoardResponse(
        settings.findById(shopId).map(CafeQrSettings::allowsMultipleCustomers).orElse(true),
        tables.findByShopIdOrderBySortOrderAscNameKeyAsc(shopId).stream()
            .filter(t -> t.isActive() || holding.containsKey(t.getId()))
            .map(
                t ->
                    new Table(
                        t.getId(),
                        t.getName(),
                        t.isActive(),
                        t.getColor(),
                        t.isShopQr(),
                        holding.getOrDefault(t.getId(), List.of()).stream()
                            .map(s -> toResponse(s, byGroup.getOrDefault(s.group().getId(), List.of()), now))
                            .toList()))
            .toList(),
        now);
  }

  private CafeTableBoardResponse.Session toResponse(Session s, List<CafeTableOrder> party, Instant now) {
    Purchase bill = s.bill();
    // The earlier version's counter records are the bill's rounds, not orders (cafe-dine-in-ux I3).
    List<CafeTableOrder> list = party.stream().filter(o -> !CafeTableOccupancy.isCounterRecord(o)).toList();
    // Paid, food still out (G1): nothing is left to collect, hand back or send on that bill.
    boolean settled = bill != null && bill.getStatus() == PurchaseStatus.COMPLETED;
    List<CafeTableOrder> waiting = list.stream().filter(o -> CafeTableOccupancy.isWaiting(o, now)).toList();
    int stalled = (int) list.stream().filter(o -> CafeTableOccupancy.isStalled(o, now)).count();
    BigDecimal prepaid = CafeTablePrepaid.of(CafeTablePrepaid.shared(list)).total();
    BigDecimal due =
        settled ? BigDecimal.ZERO : CafeTablePrepaid.toCollect(bill == null ? null : bill.getGrandTotal(), prepaid);
    BigDecimal back =
        bill == null || settled ? BigDecimal.ZERO : CafeTablePrepaid.toReturn(bill.getGrandTotal(), prepaid);
    for (CafeTableOrder o : waiting) {
      due = due.add(CafeTablePrepaid.toCollect(orderService.amountOf(o), CafeQrOrderService.paidOf(o)));
    }
    BigDecimal paid =
        list.stream()
            .filter(o -> o.getStatus() != CafeTableOrderStatus.REJECTED)
            .map(CafeQrOrderService::paidOf)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    int cooking = (int) list.stream().filter(o -> isCooking(o, now)).count();
    LastPayment last = lastPayment(bill, list);
    return new CafeTableBoardResponse.Session(
        s.group().getId(),
        bill == null ? null : bill.getId(),
        bill == null ? null : bill.getStatus().name(),
        customerName(s.group(), bill),
        s.group().getCaptainName(),
        s.group().getCreatedAt(),
        due,
        paid,
        back,
        waiting.size(),
        stalled,
        waiting.isEmpty() && stalled == 0 && (bill == null || settled || !CafeTableOccupancy.hasItems(bill)),
        itemCount(bill, list, now),
        settled ? 0 : unsentCount(bill),
        cooking,
        CafeTableServing.roundsInKitchen(bill, party) + cooking,
        s.group().getServedAt(),
        (int) list.stream().filter(o -> o.getStatus() != CafeTableOrderStatus.REJECTED).count(),
        CafeTableOccupancy.isPaidNotServed(new Session(s.group(), bill, party), now),
        last == null ? null : last.mode(),
        last == null ? null : last.at(),
        last == null ? null : last.amount(),
        waiting.stream()
            .filter(o -> o.getStatus() == CafeTableOrderStatus.CUSTOMER_SAYS_PAID)
            .map(CafeTableOrder::getPaidClaimedAt)
            .filter(Objects::nonNull)
            .max(Comparator.naturalOrder())
            .orElse(null),
        s.group().getTokenNo());
  }

  private record LastPayment(String mode, Instant at, BigDecimal amount) {}

  /**
   * The party's last recorded payment, from what the board already read (cafe-dine-in-ux G5): the
   * paid shared bill's method and time, else the latest payment on one of its phone orders. A payment
   * with no time sorts before any with one.
   */
  static LastPayment lastPayment(Purchase bill, List<CafeTableOrder> list) {
    LastPayment last = null;
    if (bill != null && bill.getStatus() == PurchaseStatus.COMPLETED) {
      last = new LastPayment(bill.getPaymentMethod(), bill.getSoldAt(), bill.getGrandTotal());
    }
    for (CafeTableOrder o : list) {
      if (o.getStatus() == CafeTableOrderStatus.REJECTED) {
        continue;
      }
      for (CafeTableOrder.Payment p : o.getPayments()) {
        if (last == null || isLater(p.getConfirmedAt(), last.at())) {
          last = new LastPayment(p.getMode(), p.getConfirmedAt(), p.getAmount());
        }
      }
    }
    return last;
  }

  private static boolean isLater(Instant at, Instant than) {
    return at != null && (than == null || at.isAfter(than));
  }

  /**
   * Items the guest has, counted by quantity as the order panel counts them (4 naan are 4): the
   * shared bill's, and those of orders whose food is not on it (waiting, or sent on a bill of
   * their own and not yet delivered). A line cancelled to zero adds nothing. (cafe-dine-in-ux A9, F8)
   */
  static int itemCount(Purchase bill, List<CafeTableOrder> list, Instant now) {
    int count = bill == null ? 0 : lines(bill.getItems());
    for (CafeTableOrder o : list) {
      boolean onSharedBill = bill != null && bill.getId() != null && bill.getId().equals(o.getPurchaseId());
      if (CafeTableOccupancy.isWaiting(o, now) || (isCooking(o, now) && !onSharedBill)) {
        count += lines(o.getItems());
      }
    }
    return count;
  }

  /**
   * Bill lines whose quantity is not what the kitchen has: the lines the next punch would send,
   * by the punch's own rule ({@code baseQuantity - kotSentQuantity}). (cafe-dine-in-ux A9)
   */
  static int unsentCount(Purchase bill) {
    if (bill == null || bill.getItems() == null) {
      return 0;
    }
    return (int) bill.getItems().stream().filter(i -> quantity(i) != sent(i)).count();
  }

  /** As the Cooking tab: sent with its ticket and bill done, in the last day, not delivered. (A9) */
  static boolean isCooking(CafeTableOrder o, Instant now) {
    return o.getStatus() == CafeTableOrderStatus.SENT
        && o.getPurchaseId() != null
        && o.getDeliveredAt() == null
        && o.getCreatedAt() != null
        && o.getCreatedAt().isAfter(now.minus(COOKING));
  }

  private static int lines(List<PurchaseItem> items) {
    return items == null ? 0 : items.stream().mapToInt(i -> Math.max(0, quantity(i))).sum();
  }

  private static int quantity(PurchaseItem i) {
    return i.getBaseQuantity() != null ? i.getBaseQuantity() : 0;
  }

  private static int sent(PurchaseItem i) {
    return i.getKotSentQuantity() != null ? i.getKotSentQuantity() : 0;
  }

  static String customerName(CafeTableGroup group, Purchase bill) {
    // A name saved on a bill with a customer account outranks the name the session opened with. A
    // General Customer bill has an account too, so a name the cashier types also wins.
    if (bill != null && StringUtils.hasText(bill.getCustomerId()) && StringUtils.hasText(bill.getCustomerName())) {
      return bill.getCustomerName();
    }
    if (StringUtils.hasText(group.getCustomerName())) {
      return group.getCustomerName();
    }
    return bill != null && StringUtils.hasText(bill.getCustomerName()) ? bill.getCustomerName() : null;
  }
}
