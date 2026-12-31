package com.inventory.product.service.vertical;

import com.inventory.product.rest.dto.response.CafeQrKitchenResponse;
import org.springframework.dao.DuplicateKeyException;
import org.bson.types.ObjectId;
import com.inventory.product.rest.dto.request.UpdatePurchaseStatusRequest;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.kot.CafeKotTicket;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.domain.model.CafePaymentTiming;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.rest.dto.request.CafeQrCashierActionRequest;
import com.inventory.product.rest.dto.request.CafeQrPaymentRequest;
import com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest;
import com.inventory.product.rest.dto.response.CafeQrCashierOrderResponse;
import com.inventory.product.rest.dto.response.CafeQrGroupResponse;
import com.inventory.product.rest.dto.response.CafeQrKotResponse;
import com.inventory.product.service.CashChange;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.PurchaseTargetedWriter;
import com.inventory.product.util.PurchaseItemRefs;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.stream.Collectors;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * What the cashier does with QR orders: see the queue, edit, take money, hand money back, reject,
 * move, merge, close, and print the KOT.
 *
 * <p>No transactions. Every write is either one conditional update or an idempotent step: the KOT
 * claims the order ({@code READY → SENT}) first, and each later step can run again and find its
 * work already done. Every write that the cashier makes re-takes the order's stock holds first
 * and keeps them to the end of the business day.
 */
@Service
@Slf4j
public class CafeQrCashierService {

  /** Why a session that paid before its food came was closed. */
  static final String SERVED = "SERVED";

  private static final int MAX_CAPTAIN = 60;

  static final Set<String> PAYMENT_MODES = Set.of("CASH", "UPI", "BANK", "CARD");
  /** Display order of the paid breakdown. */
  private static final List<String> PAYMENT_MODE_ORDER = List.of("CASH", "UPI", "CARD", "BANK");
  private static final int MERGE_RETRIES = 5;
  /** A SENT order with no bill yet is resumed only after this long; sooner, another press owns it. */
  private static final long KOT_STALL_SECONDS = 20;

  private static final Set<CafeTableOrderStatus> EDITABLE =
      Set.of(
          CafeTableOrderStatus.AWAITING_PAYMENT,
          CafeTableOrderStatus.CUSTOMER_SAYS_PAID,
          CafeTableOrderStatus.READY);

  private final CafeTableOrderRepository orders;
  private final CafeTableGroupRepository groups;
  private final CafeTableRepository tables;
  private final CafeQrSettingsRepository settingsRepository;
  private final PurchaseRepository purchases;
  private final PurchaseTargetedWriter writer;
  private final MongoTemplate mongoTemplate;
  private final CafeStockHoldService holds;
  private final CafeQrOrderService orderService;
  private final CheckoutService checkout;
  private final CafeTableBills bills;
  private final CustomerDirectory customers;
  private final CafeKotService kot;
  private final CafeTablePrepaid prepaid;
  private final CafeTableClaim claim;
  private final CafeTableSessionEnd sessionEnd;

  public CafeQrCashierService(
      CafeTableOrderRepository orders,
      CafeTableGroupRepository groups,
      CafeTableRepository tables,
      CafeQrSettingsRepository settingsRepository,
      PurchaseRepository purchases,
      PurchaseTargetedWriter writer,
      MongoTemplate mongoTemplate,
      CafeStockHoldService holds,
      CafeQrOrderService orderService,
      CheckoutService checkout,
      CafeTableBills bills,
      CustomerDirectory customers,
      CafeKotService kot,
      CafeTablePrepaid prepaid,
      CafeTableClaim claim,
      CafeTableSessionEnd sessionEnd) {
    this.orders = orders;
    this.groups = groups;
    this.tables = tables;
    this.settingsRepository = settingsRepository;
    this.purchases = purchases;
    this.writer = writer;
    this.mongoTemplate = mongoTemplate;
    this.holds = holds;
    this.orderService = orderService;
    this.checkout = checkout;
    this.bills = bills;
    this.customers = customers;
    this.kot = kot;
    this.prepaid = prepaid;
    this.claim = claim;
    this.sessionEnd = sessionEnd;
  }

  // ------------------------------------------------------------------ reads

  /**
   * Orders still waiting on the cashier, plus last week's rejected ones that still owe the guest money.
   * One indexed read; the screen groups them by table and session.
   *
   * <p>shortcut: the screen polls this. Move to the notification stream if load needs it.
   */
  public List<CafeQrCashierOrderResponse> queue(String shopId) {
    requireShop(shopId);
    List<CafeTableOrder> list =
        new ArrayList<>(orders.findByShopIdAndStatusInOrderByCreatedAtAsc(shopId, EDITABLE));
    // A day-end close can reject a paid order the guest was never refunded for; keep it visible for a week.
    Instant since = Instant.now().minus(Duration.ofDays(7));
    for (CafeTableOrder rejected :
        orders.findByShopIdAndStatusAndUpdatedAtAfter(shopId, CafeTableOrderStatus.REJECTED, since)) {
      if (CafeQrOrderService.paidOf(rejected).signum() > 0) {
        list.add(rejected);
      }
    }
    // A KOT that stopped part way (SENT, no bill id yet) stays on the screen for "Retry KOT" or reject.
    list.addAll(
        orders.findByShopIdAndStatusAndPurchaseIdIsNullAndCreatedAtAfter(
            shopId, CafeTableOrderStatus.SENT, Instant.now().minus(Duration.ofDays(2))));
    // Sent, but its own bill is not made yet.
    for (CafeTableOrder due :
        orders.findByShopIdAndStatusAndBillDueTrueAndCreatedAtAfter(
            shopId, CafeTableOrderStatus.SENT, Instant.now().minus(Duration.ofDays(2)))) {
      if (due.getPurchaseId() != null) {
        list.add(due);
      }
    }
    list.sort(Comparator.comparing(CafeTableOrder::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())));
    return respond(shopId, list);
  }

  /**
   * Open sessions, for choosing where to move an order or merge a session, each with what its guests
   * prepaid and what is still due on its bill. With {@code prepaidUnsettled}: instead, every session
   * (open or closed) whose bill is not settled yet and has prepaid money on it.
   */
  public List<CafeQrGroupResponse> openGroups(String shopId, boolean prepaidUnsettled) {
    requireShop(shopId);
    Map<String, String> tableNames = new HashMap<>();
    tables.findByShopIdOrderBySortOrderAscNameKeyAsc(shopId).forEach(t -> tableNames.put(t.getId(), t.getName()));
    List<CafeTableGroup> list;
    Map<String, Purchase> bills = new HashMap<>();
    if (prepaidUnsettled) {
      List<Purchase> open = new ArrayList<>();
      for (PurchaseStatus st : List.of(PurchaseStatus.CREATED, PurchaseStatus.PENDING)) {
        open.addAll(purchases.findByShopIdAndStatusAndCafeTableGroupIdNotNull(shopId, st));
      }
      open.stream().filter(b -> b.getCafeTableOrderId() == null).forEach(b -> bills.put(b.getCafeTableGroupId(), b));
      list = groups.findAllById(bills.keySet()).stream().filter(g -> shopId.equals(g.getShopId())).toList();
    } else {
      list = groups.findByShopIdAndStatus(shopId, CafeTableGroupStatus.OPEN);
      purchases.findAllById(list.stream().map(CafeTableGroup::getPurchaseId).filter(Objects::nonNull).toList())
          .forEach(b -> bills.put(b.getCafeTableGroupId(), b));
      list =
          list.stream()
              .filter(g -> !CafeTableOccupancy.hasEnded(g, bills.get(g.getId())))
              // Paid, and only waiting for its food: nothing to merge.
              .filter(g -> g.getSettledAt() == null || g.getPurchaseId() != null)
              .toList();
    }
    Map<String, CafeTablePrepaid.Legs> legs = prepaid.forGroups(list.stream().map(CafeTableGroup::getId).toList());
    List<CafeQrGroupResponse> out = new ArrayList<>();
    for (CafeTableGroup g : list) {
      BigDecimal paid = legs.get(g.getId()).total();
      if (prepaidUnsettled && paid.signum() <= 0) {
        continue;
      }
      Purchase bill = bills.get(g.getId());
      CafeQrGroupResponse r = new CafeQrGroupResponse();
      r.setId(g.getId());
      r.setTableId(g.getTableId());
      r.setTableName(tableNames.get(g.getTableId()));
      r.setCustomerName(CafeTableBoard.customerName(g, bill));
      r.setCustomerPhone(g.getCustomerPhone());
      r.setPurchaseId(g.getPurchaseId());
      r.setOpenedAt(g.getCreatedAt());
      r.setStatus(g.getStatus());
      r.setPrepaidAmount(paid);
      if (bill != null && bill.getGrandTotal() != null) {
        r.setBillTotal(bill.getGrandTotal());
        r.setBalanceDue(bill.getGrandTotal().subtract(paid));
      }
      out.add(r);
    }
    return out;
  }

  // ------------------------------------------------------------------ edit

  public CafeQrCashierOrderResponse edit(
      String shopId, String orderId, CafeQrPlaceOrderRequest request) {
    CafeTableOrder order = requireEditable(shopId, orderId);
    List<PurchaseItem> items = orderService.price(shopId, request);
    Map<String, Integer> before = CafeQrOrderService.wantedByLot(order.getItems());
    Map<String, Integer> after = CafeQrOrderService.wantedByLot(items);
    // 1. Hold the larger of old and new for each lot (fails, changing nothing, when stock has gone),
    //    so a save that fails below leaves the order still covered by what it had.
    Map<String, Integer> cover = new TreeMap<>(before);
    after.forEach((lot, qty) -> cover.merge(lot, qty, Math::max));
    orderService.claimAll(shopId, order.getId(), cover, new ArrayList<>(), keptUntil(order));
    orderService.reapplyVoucher(order, items);
    order.setSoldOut(false);
    order.setItems(items);
    settle(order, timing(shopId));
    CafeQrCashierOrderResponse out = save(shopId, order);
    // 2. Only now that the order is saved, trim the holds down to the new lines.
    try {
      orderService.claimAll(shopId, order.getId(), after, new ArrayList<>(), keptUntil(order));
      for (String lot : before.keySet()) {
        if (!after.containsKey(lot)) {
          holds.release(shopId, lot, order.getId());
        }
      }
    } catch (RuntimeException e) {
      // Over-holding is the safe direction; the next cashier action or the end of the day clears it.
      log.warn("Could not trim holds of order {} after edit", order.getId(), e);
    }
    return out;
  }

  public CafeQrCashierOrderResponse addPayment(
      String shopId, String userId, String orderId, CafeQrPaymentRequest request) {
    CafeTableOrder order = requireEditable(shopId, orderId);
    List<CafeTableOrder.Payment> legs = paymentLegs(request);
    BigDecimal cash = BigDecimal.ZERO;
    BigDecimal nonCash = BigDecimal.ZERO;
    for (CafeTableOrder.Payment leg : legs) {
      if ("CASH".equals(leg.getMode())) {
        cash = leg.getAmount();
      } else {
        nonCash = leg.getAmount();
      }
    }
    // Extra cash is change, not payment: it goes in Customer paid. Extra UPI / card / bank is
    // money the shop holds, so it is still recorded and shows as "return".
    BigDecimal due = orderService.amountOf(order).subtract(CafeQrOrderService.paidOf(order));
    BigDecimal cashLimit = due.subtract(nonCash).max(BigDecimal.ZERO);
    if (cash.compareTo(cashLimit) > 0) {
      throw new ValidationException(
          "Cash is more than what is due (" + cashLimit.setScale(2, RoundingMode.HALF_UP).toPlainString()
              + "). Enter what the customer handed over in Customer paid.");
    }
    CashChange.Result change = CashChange.of(cash, request.getCashReceived());
    Instant now = Instant.now();
    for (CafeTableOrder.Payment leg : legs) {
      leg.setConfirmedBy(userId);
      leg.setConfirmedAt(now);
      if (change != null && "CASH".equals(leg.getMode())) {
        leg.setCashReceived(change.cashReceived());
        leg.setChangeReturned(change.changeReturned());
      }
      order.getPayments().add(leg);
    }
    settle(order, timing(shopId));
    // The money is recorded first: a guest who paid after the hold ran out must not leave the
    // cashier with nowhere to enter it. Then try to keep the stock; if it is gone the order is
    // flagged sold out and the paid amount is refunded through the ordinary refund.
    CafeTableOrder saved = saveOrder(order);
    boolean soldOut;
    try {
      keepHolds(saved);
      soldOut = false;
    } catch (BaseException e) {
      log.info("Payment on order {} recorded but its stock could not be kept: {}", saved.getId(), e.getMessage());
      soldOut = true;
    }
    if (soldOut != saved.isSoldOut()) {
      saved.setSoldOut(soldOut);
      try {
        saved = saveOrder(saved);
      } catch (BaseException e) {
        log.warn("Could not flag order {} sold out; the payment is saved", saved.getId());
      }
    }
    return respond(shopId, List.of(saved)).get(0);
  }

  public CafeQrCashierOrderResponse addRefund(
      String shopId, String userId, String orderId, CafeQrPaymentRequest request) {
    CafeTableOrder order = orders.findByIdAndShopId(orderId, shopId).orElseThrow(() -> notFound(orderId));
    BigDecimal amount = money(request.getAmount());
    String mode = mode(request.getMode());
    if (amount.compareTo(CafeQrOrderService.paidOf(order)) > 0) {
      throw new ValidationException("Can't hand back more than was paid");
    }
    CafeTableOrder.Refund refund = new CafeTableOrder.Refund();
    refund.setMode(mode);
    refund.setAmount(amount);
    refund.setBy(userId);
    refund.setAt(Instant.now());
    refund.setReason(request.getReason());
    if (order.getStatus() == CafeTableOrderStatus.SENT && isBilled(shopId, order)) {
      throw new ValidationException("This order is already billed. Use Return to customer to give money back.");
    }
    if (order.getStatus() == CafeTableOrderStatus.SENT && order.getOwnBillId() != null) {
      // A retry completes the bill for what was paid, so the money must still be in the drawer.
      throw new ValidationException("The bill is not made yet. Reject the order before handing money back.");
    }
    order.getRefunds().add(refund);
    if (EDITABLE.contains(order.getStatus())) {
      settle(order, timing(shopId));
    }
    return save(shopId, order);
  }

  public CafeQrCashierOrderResponse reject(
      String shopId, String userId, String orderId, String reason) {
    requireShop(shopId);
    CafeTableOrder current = orders.findByIdAndShopId(orderId, shopId).orElseThrow(() -> notFound(orderId));
    if (isKotPending(current) || isBillDue(current)) {
      return rejectStalledKot(shopId, userId, current, reason);
    }
    CafeTableOrder order = requireEditable(shopId, orderId);
    order.setStatus(CafeTableOrderStatus.REJECTED);
    order.setRejectReason(StringUtils.hasText(reason) ? reason.trim() : null);
    order.setRejectedBy(userId);
    order.setRejectedAt(Instant.now());
    CafeQrCashierOrderResponse out = save(shopId, order);
    releaseHolds(order);
    orderService.releaseVoucher(order);
    return out;
  }

  /**
   * Rejects an order whose KOT stopped part way: takes it back off the bill (its lines may already be
   * there), releases its stock and leaves any money it was paid as "return Rs X" until refunded.
   * Refused while a press is still running on it.
   */
  private CafeQrCashierOrderResponse rejectStalledKot(
      String shopId, String userId, CafeTableOrder order, String reason) {
    CafeTableGroup group = groups.findByIdAndShopId(order.getGroupId(), shopId).orElse(null);
    String billId = order.getOwnBillId() != null ? order.getOwnBillId() : group == null ? null : group.getPurchaseId();
    Purchase bill =
        billId == null ? null : purchases.findById(billId).filter(p -> shopId.equals(p.getShopId())).orElse(null);
    String prefix = "qr:" + order.getId() + ":";
    boolean linesOnBill = linesOn(bill, prefix);
    // An own bill holds nothing else, so only completing it settles the order: one cancelled in Sell does not.
    boolean ownBill = order.getOwnBillId() != null;
    boolean settled = bill != null && (ownBill ? bill.getStatus() == PurchaseStatus.COMPLETED : !isOpen(bill));
    if (linesOnBill && settled) {
      throw new ValidationException(
          "This order's lines are already on a settled bill and can't be rejected. Press Retry KOT to finish it.");
    }
    boolean billDue = isBillDue(order);
    // A failed bill goes first: a retry on another screen may have completed it since it was read.
    if (billDue) {
      removeOwnBill(bill);
    }
    Instant now = Instant.now();
    Criteria stillWaiting =
        Criteria.where("_id").is(order.getId())
            .and("shopId").is(shopId)
            .and("status").is(CafeTableOrderStatus.SENT);
    // A failed bill is the cashier's to reject at once; a KOT with no bill yet may still be running.
    if (billDue) {
      stillWaiting.and("billDue").is(true);
    } else {
      stillWaiting.and("purchaseId").is(null).and("updatedAt").lt(now.minusSeconds(KOT_STALL_SECONDS));
    }
    CafeTableOrder claimed =
        mongoTemplate.findAndModify(
            Query.query(stillWaiting),
            new Update()
                .set("status", CafeTableOrderStatus.REJECTED)
                .set("rejectReason", StringUtils.hasText(reason) ? reason.trim() : "KOT failed")
                .set("rejectedBy", userId)
                .set("rejectedAt", now)
                .set("updatedAt", now)
                .inc("version", 1),
            FindAndModifyOptions.options().returnNew(true),
            CafeTableOrder.class);
    if (claimed == null) {
      throw new BaseException(ErrorCode.CAFE_ORDER_CHANGED, ErrorCode.CAFE_ORDER_CHANGED.getMessage());
    }
    if (ownBill) {
      // Only now is it sure no press is still making it.
      if (!billDue) {
        removeOwnBill(bill);
      }
    } else if (linesOnBill) {
      removeOrderLines(shopId, bill.getId(), prefix);
    }
    releaseHolds(claimed);
    orderService.releaseVoucher(claimed);
    return respond(shopId, List.of(claimed)).get(0);
  }

  /** Deletes an order's unfinished bill. A cancelled one stays as the record of what happened in Sell. */
  private void removeOwnBill(Purchase bill) {
    if (bill == null || bill.getStatus() == PurchaseStatus.CANCELLED) {
      return;
    }
    Query unfinished =
        Query.query(Criteria.where("_id").is(bill.getId()).and("status").ne(PurchaseStatus.COMPLETED));
    if (mongoTemplate.remove(unfinished, Purchase.class).getDeletedCount() == 0) {
      throw new BaseException(ErrorCode.CAFE_ORDER_CHANGED, ErrorCode.CAFE_ORDER_CHANGED.getMessage());
    }
  }

  private static boolean linesOn(Purchase bill, String prefix) {
    return bill != null
        && bill.getItems() != null
        && bill.getItems().stream().anyMatch(i -> i.getLineRef() != null && i.getLineRef().startsWith(prefix));
  }

  private static boolean isOpen(Purchase bill) {
    return bill.getStatus() == PurchaseStatus.CREATED || bill.getStatus() == PurchaseStatus.PENDING;
  }

  private void removeOrderLines(String shopId, String billId, String prefix) {
    changeLines(
        shopId,
        billId,
        lines -> lines.removeIf(i -> i.getLineRef() != null && i.getLineRef().startsWith(prefix)));
  }

  /** {@code change} may run more than once, each time on the bill's lines as they are by then. */
  private void changeLines(String shopId, String billId, Consumer<List<PurchaseItem>> change) {
    PurchaseTargetedWriter.CartWrite written =
        PurchaseTargetedWriter.retrying(
            () -> {
              Purchase bill = bills.openBill(shopId, billId);
              Document before = writer.snapshot(bill);
              List<PurchaseItem> lines = bill.getItems() == null ? new ArrayList<>() : bill.getItems();
              change.accept(lines);
              checkout.applyCartTotals(bill, lines, BillingMode.REGULAR);
              bill.setUpdatedAt(Instant.now());
              return writer.writeCart(shopId, bill, before);
            });
    if (written == PurchaseTargetedWriter.CartWrite.UNADDRESSABLE) {
      throw new BaseException(ErrorCode.BILL_NOT_OPEN, "The table's bill could not be updated. Try again.");
    }
  }

  /** Sent to the kitchen, but its own bill did not complete. */
  private static boolean isBillDue(CafeTableOrder order) {
    return order.getStatus() == CafeTableOrderStatus.SENT && order.isBillDue() && order.getPurchaseId() != null;
  }

  /** The KOT was claimed (SENT) but the bill id was never recorded: the steps after the claim did not all finish. */
  static boolean isKotPending(CafeTableOrder order) {
    return order.getStatus() == CafeTableOrderStatus.SENT && order.getPurchaseId() == null;
  }

  public CafeQrCashierOrderResponse move(String shopId, String orderId, String targetGroupId) {
    CafeTableOrder order = requireEditable(shopId, orderId);
    CafeTableGroup target = targetGroup(shopId, targetGroupId);
    if (!target.getTableId().equals(order.getTableId())) {
      throw new ValidationException("An order can only move to a session at the same table");
    }
    joinSession(order, target);
    CafeQrCashierOrderResponse out = save(shopId, order);
    nameSession(target, order.getCustomerName(), order.getCustomerPhone());
    return out;
  }

  /** The order takes the session's guest, but keeps its own where the session names none. */
  private static void joinSession(CafeTableOrder order, CafeTableGroup target) {
    order.setGroupId(target.getId());
    if (StringUtils.hasText(target.getCustomerName())) {
      order.setCustomerName(target.getCustomerName());
    }
    if (StringUtils.hasText(target.getCustomerPhone())) {
      order.setCustomerPhone(target.getCustomerPhone());
    }
  }

  /** A counter session may have no name or phone; it takes the guest's who joins it. */
  private void nameSession(CafeTableGroup target, String name, String phone) {
    Update update = new Update();
    // Still blank in the write too: a guest may have joined since the session was read.
    Criteria stillNameless = Criteria.where("_id").is(target.getId());
    if (!StringUtils.hasText(target.getCustomerName()) && StringUtils.hasText(name)) {
      target.setCustomerName(name);
      update.set("customerName", name);
      stillNameless.and("customerName").in(null, "");
    }
    if (!StringUtils.hasText(target.getCustomerPhone()) && StringUtils.hasText(phone)) {
      target.setCustomerPhone(phone);
      update.set("customerPhone", phone);
      stillNameless.and("customerPhone").in(null, "");
    }
    if (!update.getUpdateObject().isEmpty()) {
      mongoTemplate.updateFirst(Query.query(stillNameless), update, CafeTableGroup.class);
    }
  }

  /**
   * Folds a session into another at the same table: its orders move, and if both have a bill the
   * source's lines move onto the target's (kitchen tickets keep pointing at the old bill id).
   */
  public void mergeGroups(String shopId, String sourceId, String targetId) {
    if (sourceId.equals(targetId)) {
      throw new ValidationException("Pick a different session to merge into");
    }
    CafeTableGroup source = openGroup(shopId, sourceId);
    CafeTableGroup target = targetGroup(shopId, targetId);
    if (!source.getTableId().equals(target.getTableId())) {
      throw new ValidationException("Sessions can only be merged at the same table");
    }
    // Every step is safe to run again, and the source bill is cancelled and the session closed last,
    // so a merge that stopped part way is finished by pressing merge again.
    Purchase from = billOf(source);
    if (from != null && !isOpen(from) && from.getStatus() != PurchaseStatus.CANCELLED) {
      throw sessionClosed();
    }
    // Cancelled: an earlier press already moved its lines, and only the steps after that are left.
    String sourceBill =
        from != null && from.getStatus() == PurchaseStatus.CANCELLED ? null : source.getPurchaseId();
    String targetBill = target.getPurchaseId();
    Purchase moved = null;
    Set<String> copied = new HashSet<>();
    if (sourceBill != null) {
      // Link the source bill to the target only if the target still has none (a first press may be racing).
      CafeTableGroup linked =
          mongoTemplate.findAndModify(
              Query.query(
                  Criteria.where("_id").is(target.getId())
                      .orOperator(Criteria.where("purchaseId").is(null), Criteria.where("purchaseId").exists(false))),
              new Update().set("purchaseId", sourceBill),
              FindAndModifyOptions.options().returnNew(true),
              CafeTableGroup.class);
      targetBill = linked != null ? sourceBill : groups.findById(target.getId()).orElseThrow().getPurchaseId();
      if (sourceBill.equals(targetBill)) {
        mongoTemplate.updateFirst(
            Query.query(Criteria.where("_id").is(sourceBill).and("shopId").is(shopId)),
            new Update().set("cafeTableGroupId", target.getId()),
            Purchase.class);
      } else {
        moved = moveBillLines(shopId, sourceBill, targetBill, copied);
      }
    }
    nameSession(target, source.getCustomerName(), source.getCustomerPhone());
    if (target.getCaptainName() == null && source.getCaptainName() != null) {
      setCaptain(shopId, target.getId(), source.getCaptainName());
    }
    for (CafeTableOrder o : orders.findByGroupId(source.getId())) {
      joinSession(o, target);
      saveRaw(o);
    }
    if (moved != null) {
      cancelMovedBill(shopId, moved, targetBill, copied);
    }
    closeGroupRaw(source.getId(), "MERGED:" + target.getId());
  }

  /** Free table. Ends a session: its still-waiting orders are rejected and their holds released; its bill is untouched. */
  public void closeGroup(String shopId, String userId, String groupId) {
    CafeTableGroup group = freeableGroup(shopId, groupId);
    // Close first: a guest order placed meanwhile is refused, so none slips in after the sweep below.
    closeGroupRaw(group.getId(), "CASHIER");
    claim.release(group.getTableId(), group.getId());
    for (CafeTableOrder o : orders.findByGroupId(group.getId())) {
      if (EDITABLE.contains(o.getStatus())) {
        sessionEnd.reject(o, userId);
      }
    }
  }

  // ------------------------------------------------------------------ cooking and delivered

  /** Sent orders of the last 24 hours. One whose KOT did not finish is still on the queue instead. */
  public CafeQrKitchenResponse kitchen(String shopId) {
    requireShop(shopId);
    List<CafeTableOrder> sent =
        orders.findByShopIdAndStatusAndCreatedAtAfter(
                shopId, CafeTableOrderStatus.SENT, Instant.now().minus(Duration.ofDays(1)))
            .stream()
            .filter(o -> !isKotPending(o) && !isBillDue(o))
            .sorted(Comparator.comparing(CafeTableOrder::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())))
            .toList();
    CafeQrKitchenResponse out = new CafeQrKitchenResponse();
    List<CafeQrCashierOrderResponse> all = respond(shopId, sent);
    out.setCooking(all.stream().filter(o -> o.getDeliveredAt() == null).toList());
    out.setDelivered(all.stream().filter(o -> o.getDeliveredAt() != null).toList());
    return out;
  }

  public CafeQrCashierOrderResponse delivered(String shopId, String orderId, boolean delivered) {
    requireShop(shopId);
    CafeTableOrder order = orders.findByIdAndShopId(orderId, shopId).orElseThrow(() -> notFound(orderId));
    if (order.getStatus() != CafeTableOrderStatus.SENT) {
      throw new ValidationException("Only an order sent to the kitchen can be delivered");
    }
    order.setDeliveredAt(delivered ? Instant.now() : null);
    // Field-level, so a KOT retry writing the bill on the same order is not undone.
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(order.getId()).and("shopId").is(shopId)),
        delivered ? new Update().set("deliveredAt", order.getDeliveredAt()) : new Update().unset("deliveredAt"),
        CafeTableOrder.class);
    if (order.getSettledBillId() != null) {
      endWhenServed(shopId, order.getGroupId(), delivered);
    }
    return respond(shopId, List.of(order)).get(0);
  }

  /** A session that paid before its food came ends with the last delivery; undoing that opens it again. */
  private void endWhenServed(String shopId, String groupId, boolean delivered) {
    Criteria served = Criteria.where("_id").is(groupId).and("shopId").is(shopId).and("purchaseId").is(null);
    if (!delivered) {
      mongoTemplate.updateFirst(
          Query.query(served.and("closedReason").is(SERVED)),
          new Update().set("status", CafeTableGroupStatus.OPEN).unset("closedReason"),
          CafeTableGroup.class);
      return;
    }
    Instant now = Instant.now();
    if (orders.findByGroupId(groupId).stream()
        .anyMatch(o -> CafeTableOccupancy.isCooking(o, now) || CafeTableOccupancy.isWaiting(o, now))) {
      return;
    }
    CafeTableGroup ended =
        mongoTemplate.findAndModify(
            Query.query(served.and("status").is(CafeTableGroupStatus.OPEN)),
            new Update().set("status", CafeTableGroupStatus.CLOSED).set("closedReason", SERVED),
            CafeTableGroup.class);
    if (ended != null) {
      claim.release(ended.getTableId(), groupId);
    }
  }

  /** Who serves the table; blank takes the name off. */
  public void setCaptain(String shopId, String groupId, String name) {
    requireShop(shopId);
    String clean = CafeQrOrderService.cleanNote(name);
    if (clean != null && clean.length() > MAX_CAPTAIN) {
      throw new ValidationException("A name can have at most " + MAX_CAPTAIN + " letters");
    }
    long matched =
        mongoTemplate
            .updateFirst(
                Query.query(Criteria.where("_id").is(groupId).and("shopId").is(shopId)),
                StringUtils.hasText(clean)
                    ? new Update().set("captainName", clean)
                    : new Update().unset("captainName"),
                CafeTableGroup.class)
            .getMatchedCount();
    if (matched == 0) {
      throw new ResourceNotFoundException("Session", "id", groupId);
    }
  }

  // ------------------------------------------------------------------ KOT

  /**
   * Sends one order to the kitchen. Each step is idempotent, so a press that fails part way is
   * pressed again and carries on:
   * <ol>
   *   <li>claim the order, {@code READY → SENT}, with a punch id (a replay finds it SENT);
   *   <li>make the session's bill if it has none;
   *   <li>put the order's lines on the bill, once, keeping the price the guest saw;
   *   <li>drop the order's stock holds (the bill's own line now reserves the stock);
   *   <li>punch the bill, which prints the new quantity only.
   * </ol>
   */
  public CafeQrKotResponse kot(String shopId, String userId, String orderId) {
    CafeTableOrder order = orders.findByIdAndShopId(orderId, shopId).orElseThrow(() -> notFound(orderId));
    if (order.getStatus() == CafeTableOrderStatus.READY) {
      BigDecimal paid = CafeQrOrderService.paidOf(order);
      BigDecimal amount = paid.signum() > 0 ? orderService.amountOf(order) : null;
      boolean ownBill = amount != null && paid.compareTo(amount) >= 0;
      // What would leave the kitchen with no bill, or the order stranded in SENT, is refused before
      // the claim is spent.
      if (ownBill) {
        if (paid.compareTo(amount) > 0) {
          throw new ValidationException(
              "Hand back " + paid.subtract(amount).setScale(2, RoundingMode.HALF_UP).toPlainString()
                  + " to the guest first.");
        }
        checkout.assertCanBill(shopId, amount);
      } else {
        CafeTableGroup g = groups.findByIdAndShopId(order.getGroupId(), shopId).orElseThrow(() -> notFound(orderId));
        if (g.getPurchaseId() != null) {
          bills.openBill(shopId, g.getPurchaseId());
        }
      }
      keepHolds(order);
      Update claim = new Update();
      claim.set("paidInFull", ownBill);
      if (ownBill) {
        claim.set("ownBillId", new ObjectId().toHexString()).set("billDue", true);
      }
      CafeTableOrder claimed =
          mongoTemplate.findAndModify(
              Query.query(
                  Criteria.where("_id").is(order.getId())
                      .and("shopId").is(shopId)
                      .and("status").is(CafeTableOrderStatus.READY)),
              claim
                  .set("status", CafeTableOrderStatus.SENT)
                  .set("punchId", UUID.randomUUID().toString())
                  .set("soldOut", false)
                  .set("updatedAt", Instant.now())
                  // Raw updates skip @Version; bump it so a stale edit/payment save fails instead of undoing the claim.
                  .inc("version", 1),
              FindAndModifyOptions.options().returnNew(true),
              CafeTableOrder.class);
      if (claimed != null) {
        order = claimed;
      } else {
        order = orders.findByIdAndShopId(orderId, shopId).orElseThrow(() -> notFound(orderId));
        // Lost the claim. A press still in flight owns the steps; only a stalled one is resumed.
        boolean inFlight =
            order.getStatus() == CafeTableOrderStatus.SENT
                && order.getPurchaseId() == null
                && order.getUpdatedAt() != null
                && order.getUpdatedAt().isAfter(Instant.now().minusSeconds(KOT_STALL_SECONDS));
        if (inFlight) {
          throw new BaseException(ErrorCode.CAFE_ORDER_CHANGED, ErrorCode.CAFE_ORDER_CHANGED.getMessage());
        }
      }
    }
    if (order.getStatus() != CafeTableOrderStatus.SENT || order.getPunchId() == null) {
      throw new ValidationException("This order is not ready for the kitchen. Collect payment first.");
    }
    CafeTableGroup group = groups.findByIdAndShopId(order.getGroupId(), shopId).orElseThrow(() -> notFound(orderId));
    if (order.getOwnBillId() != null) {
      return billAlone(shopId, userId, group, order);
    }
    Purchase onGroupBill =
        group.getPurchaseId() == null
            ? null
            : purchases.findById(group.getPurchaseId()).filter(p -> shopId.equals(p.getShopId())).orElse(null);
    if (onGroupBill != null && !isOpen(onGroupBill) && linesOn(onGroupBill, "qr:" + order.getId() + ":")) {
      // A retry after the bill was settled with this order's lines already on it: nothing is left
      // to write, so just record the bill and finish. The settled bill is not touched.
      return finishOnSettledBill(shopId, order, onGroupBill);
    }
    Purchase bill = bills.ensureTableBill(shopId, userId, group, order.getTableName());
    appendLines(shopId, bill.getId(), order);
    releaseHolds(order);
    // Dine in is only for unsent lines the Sell screen added; a guest order's lines carry their own type.
    List<CafeKotTicket> tickets =
        kot.punch(shopId, userId, bill.getId(), "qr-" + order.getPunchId(), CafeOrderType.DINE_IN);
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(order.getId())),
        new Update().set("purchaseId", bill.getId()),
        CafeTableOrder.class);
    order.setPurchaseId(bill.getId());
    CafeQrKotResponse out = new CafeQrKotResponse();
    out.setOrder(respond(shopId, List.of(order)).get(0));
    out.setTickets(tickets);
    out.setPurchaseId(bill.getId());
    return out;
  }

  /** A paid order: its own bill takes its lines, the kitchen gets the ticket, the bill is completed. */
  private CafeQrKotResponse billAlone(String shopId, String userId, CafeTableGroup group, CafeTableOrder order) {
    Purchase bill = purchases.findById(order.getOwnBillId()).orElse(null);
    if (bill != null && bill.getStatus() == PurchaseStatus.COMPLETED) {
      releaseHolds(order);
      recordBill(order, bill.getId(), false);
      return kotResponse(shopId, order, kot.listKots(shopId, bill.getId()), null);
    }
    if (bill == null) {
      bill = bills.newBill(shopId, userId, group, order.getTableName());
      bill.setId(order.getOwnBillId());
      bill.setCafeTableOrderId(order.getId());
      try {
        bill = purchases.insert(bill);
      } catch (DuplicateKeyException replay) {
        bill = bills.openBill(shopId, order.getOwnBillId());
      }
    }
    appendLines(shopId, bill.getId(), order);
    releaseHolds(order);
    List<CafeKotTicket> tickets =
        kot.punch(shopId, userId, bill.getId(), "qr-" + order.getPunchId(), CafeOrderType.DINE_IN);
    recordBill(order, bill.getId(), true);
    String error = null;
    try {
      completeBill(shopId, userId, bill.getId(), order);
      recordBill(order, bill.getId(), false);
    } catch (RuntimeException e) {
      // The kitchen already has the food to cook: say so and keep the order on screen for a retry.
      log.warn("Could not complete bill {} of order {}", bill.getId(), order.getId(), e);
      error = e instanceof BaseException || e instanceof ValidationException
          ? e.getMessage()
          : "The bill could not be made. Try again.";
    }
    return kotResponse(shopId, order, tickets, error);
  }

  private void recordBill(CafeTableOrder order, String billId, boolean due) {
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(order.getId())),
        new Update().set("purchaseId", billId).set("billDue", due),
        CafeTableOrder.class);
    order.setPurchaseId(billId);
    order.setBillDue(due);
  }

  /** The counter takes nothing: the order's recorded payments are folded in as the bill's split. */
  private void completeBill(String shopId, String userId, String billId, CafeTableOrder order) {
    CafeTablePrepaid.Legs legs = CafeTablePrepaid.of(List.of(order));
    UpdatePurchaseStatusRequest request = new UpdatePurchaseStatusRequest();
    request.setPurchaseId(billId);
    request.setPaymentMethod(
        legs.online().signum() == 0 ? "CASH" : legs.cash().signum() == 0 ? "ONLINE" : "CASH_ONLINE");
    // A new bill is held first: completion is only allowed from PENDING.
    for (PurchaseStatus step : List.of(PurchaseStatus.PENDING, PurchaseStatus.COMPLETED)) {
      request.setStatus(step);
      checkout.settle(shopId, userId, request.copy());
    }
  }

  private CafeQrKotResponse kotResponse(
      String shopId, CafeTableOrder order, List<CafeKotTicket> tickets, String billError) {
    CafeQrKotResponse out = new CafeQrKotResponse();
    out.setOrder(respond(shopId, List.of(order)).get(0));
    out.setTickets(tickets);
    out.setPurchaseId(order.getPurchaseId());
    out.setBillError(billError);
    return out;
  }

  private CafeQrKotResponse finishOnSettledBill(String shopId, CafeTableOrder order, Purchase bill) {
    releaseHolds(order);
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(order.getId())),
        new Update().set("purchaseId", bill.getId()),
        CafeTableOrder.class);
    order.setPurchaseId(bill.getId());
    CafeQrKotResponse out = new CafeQrKotResponse();
    out.setOrder(respond(shopId, List.of(order)).get(0));
    out.setTickets(List.of());
    out.setPurchaseId(bill.getId());
    return out;
  }

  /** Puts the order's lines on the bill once; a repeat finds them by their line refs and does nothing. */
  private void appendLines(String shopId, String billId, CafeTableOrder order) {
    String prefix = "qr:" + order.getId() + ":";
    changeLines(
        shopId,
        billId,
        lines -> {
          // A repeat adds nothing but still rewrites the totals.
          if (lines.stream().anyMatch(i -> i.getLineRef() != null && i.getLineRef().startsWith(prefix))) {
            return;
          }
          int n = 0;
          for (PurchaseItem item : order.getItems()) {
            item.setLineRef(prefix + n++);
            // On the line, not only the order: a press for another order may be the one that sends it.
            item.setOrderType(CafeOrderType.orDineIn(order.getOrderType()));
            lines.add(item);
          }
        });
  }

  /**
   * Cancels the emptied source bill, only as it was copied. A line added, changed or sent to the
   * kitchen meanwhile is copied across first.
   */
  private void cancelMovedBill(String shopId, Purchase moved, String toId, Set<String> copied) {
    String fromId = moved.getId();
    // A null copy means another press cancelled it, after copying its lines itself.
    for (int retry = 0; moved != null && !writer.cancelIfUnchanged(shopId, moved); retry++) {
      Purchase now = purchases.findById(fromId).orElseThrow(() -> notFound(fromId));
      if (now.getStatus() == PurchaseStatus.CANCELLED) {
        return;
      }
      if (!isOpen(now)) {
        // Its lines are now on both bills, and the guest has paid for them once.
        throw new BaseException(
            ErrorCode.BILL_NOT_OPEN,
            "The other bill was settled during the merge. Remove its items from this bill.");
      }
      if (retry == MERGE_RETRIES) {
        throw new BaseException(
            ErrorCode.CAFE_ORDER_CHANGED, "The other bill kept changing. Press merge again.");
      }
      moved = moveBillLines(shopId, fromId, toId, copied);
    }
  }

  /**
   * Copies the source bill's lines onto the target, over any copy made earlier (found by line ref),
   * and returns the source as copied. Cancelling it is the caller's last step.
   */
  private Purchase moveBillLines(String shopId, String fromId, String toId, Set<String> copied) {
    Purchase from =
        purchases.findById(fromId).filter(p -> shopId.equals(p.getShopId())).orElseThrow(() -> notFound(fromId));
    if (from.getStatus() == PurchaseStatus.CANCELLED) {
      return null; // an earlier press already moved them
    }
    Map<String, PurchaseItem> latest = new LinkedHashMap<>();
    Map<String, Integer> unnamed = new HashMap<>();
    for (PurchaseItem item : from.getItems() == null ? List.<PurchaseItem>of() : from.getItems()) {
      // A line with no ref gets a fixed one, so a repeat of this move does not add it twice.
      if (item.getLineRef() == null) {
        String sold = PurchaseItemRefs.lineKey(item);
        item.setLineRef("mv:" + fromId + ":" + sold + ":" + unnamed.merge(sold, 1, Integer::sum));
      }
      latest.put(item.getLineRef(), item);
    }
    changeLines(
        shopId,
        toId,
        merged -> {
          // Gone from the source since the last copy.
          merged.removeIf(i -> copied.contains(i.getLineRef()) && !latest.containsKey(i.getLineRef()));
          Map<String, PurchaseItem> missing = new LinkedHashMap<>(latest);
          merged.replaceAll(
              i -> {
                PurchaseItem source = missing.remove(i.getLineRef());
                if (source == null) {
                  return i;
                }
                // What the kitchen was sent from either bill stays sent.
                if (i.getKotSentQuantity() != null
                    && (source.getKotSentQuantity() == null
                        || i.getKotSentQuantity() > source.getKotSentQuantity())) {
                  source.setKotSentQuantity(i.getKotSentQuantity());
                }
                return source;
              });
          merged.addAll(missing.values());
        });
    copied.addAll(latest.keySet());
    return from;
  }

  // ------------------------------------------------------------------ helpers

  /** Re-takes the order's holds (replacing its own entries) and keeps them to the end of the business day. */
  private void keepHolds(CafeTableOrder order) {
    Map<String, Integer> wanted = CafeQrOrderService.wantedByLot(order.getItems());
    orderService.claimAll(order.getShopId(), order.getId(), wanted, new ArrayList<>(), keptUntil(order));
  }

  /** A cashier-kept hold lasts to the end of its group's business day (IST). */
  private Instant keptUntil(CafeTableOrder order) {
    CafeTableGroup group = groups.findByIdAndShopId(order.getGroupId(), order.getShopId()).orElse(null);
    LocalDate day =
        group != null && group.getBusinessDate() != null
            ? LocalDate.parse(group.getBusinessDate())
            : LocalDate.now(CafeHoldPolicy.BUSINESS_ZONE);
    return CafeHoldPolicy.keptUntil(day);
  }

  private void releaseHolds(CafeTableOrder order) {
    for (String lot : CafeQrOrderService.heldLots(order)) {
      holds.release(order.getShopId(), lot, order.getId());
    }
  }

  /**
   * Pay last: READY at once. Pay first: READY once what was paid covers the amount, back to
   * waiting when an edit raises the amount above it ("collect ₹D more").
   */
  private void settle(CafeTableOrder order, CafePaymentTiming timing) {
    BigDecimal paid = CafeQrOrderService.paidOf(order);
    BigDecimal balance = orderService.amountOf(order).subtract(paid);
    order.setPaidInFull(paid.signum() > 0 && balance.signum() <= 0);
    if (timing == CafePaymentTiming.PAY_LAST) {
      order.setStatus(CafeTableOrderStatus.READY);
      return;
    }
    if (balance.signum() <= 0) {
      order.setStatus(CafeTableOrderStatus.READY);
    } else if (order.getStatus() == CafeTableOrderStatus.READY) {
      order.setStatus(CafeTableOrderStatus.AWAITING_PAYMENT);
    }
  }

  private CafePaymentTiming timing(String shopId) {
    return settingsRepository.findById(shopId).map(CafeQrSettings::getPaymentTiming).orElse(CafePaymentTiming.PAY_LAST);
  }

  private CafeQrCashierOrderResponse save(String shopId, CafeTableOrder order) {
    return respond(shopId, List.of(saveOrder(order))).get(0);
  }

  private CafeTableOrder saveOrder(CafeTableOrder order) {
    order.setUpdatedAt(Instant.now());
    try {
      return orders.save(order);
    } catch (OptimisticLockingFailureException e) {
      throw new BaseException(ErrorCode.CAFE_ORDER_CHANGED, ErrorCode.CAFE_ORDER_CHANGED.getMessage());
    }
  }

  private void saveRaw(CafeTableOrder order) {
    order.setUpdatedAt(Instant.now());
    orders.save(order);
  }

  /** Status-only write: never overwrites a bill id another press just set on the group. */
  private void closeGroupRaw(String groupId, String reason) {
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(groupId)),
        new Update().set("status", CafeTableGroupStatus.CLOSED).set("closedReason", reason),
        CafeTableGroup.class);
  }

  private List<CafeQrCashierOrderResponse> respond(String shopId, List<CafeTableOrder> list) {
    Set<String> lots = new HashSet<>();
    Set<String> phones = new HashSet<>();
    for (CafeTableOrder o : list) {
      lots.addAll(CafeQrOrderService.heldLots(o));
      if (o.getCustomerPhone() != null) {
        phones.add(o.getCustomerPhone());
      }
    }
    Map<String, Set<String>> live = holds.liveOrderIdsByLot(shopId, lots);
    Map<String, CustomerDirectory.Match> matched = phones.isEmpty() ? Map.of() : customers.findByPhones(shopId, phones);
    Map<String, String> tableIds = new HashMap<>();
    Map<String, Purchase> billed = billedBills(shopId, list);
    List<CafeQrCashierOrderResponse> out = new ArrayList<>();
    for (CafeTableOrder o : list) {
      CafeQrCashierOrderResponse r = new CafeQrCashierOrderResponse();
      r.setId(o.getId());
      r.setOrderNo(o.getOrderNo());
      r.setTableId(o.getTableId());
      r.setTableName(o.getTableName());
      r.setGroupId(o.getGroupId());
      r.setOrderType(CafeOrderType.orDineIn(o.getOrderType()));
      r.setStatus(o.getStatus());
      // Screens from before counter orders expect a name on every order.
      r.setCustomerName(o.isCounter() && o.getCustomerName() == null ? "Guest" : o.getCustomerName());
      r.setCustomerPhone(o.getCustomerPhone());
      CustomerDirectory.Match c = o.getCustomerPhone() == null ? null : matched.get(o.getCustomerPhone());
      if (c != null) {
        r.setExistingCustomerId(c.id());
        r.setExistingCustomerName(c.name());
      }
      // The bill's own arithmetic first: it also fills each line's total.
      BigDecimal amount = orderService.amountOf(o);
      List<CafeQrCashierOrderResponse.Line> lines = new ArrayList<>();
      for (PurchaseItem item : o.getItems()) {
        CafeQrCashierOrderResponse.Line l = new CafeQrCashierOrderResponse.Line();
        l.setSellableRef(item.getSellableRef());
        l.setName(item.getName());
        l.setQuantity(item.getBaseQuantity() == null ? 0 : item.getBaseQuantity());
        l.setUnitPrice(item.getPriceToRetail());
        l.setLineTotal(item.amountBeforeVoucher());
        l.setNote(item.getNote());
        if (item.getExtras() != null && !item.getExtras().isEmpty()) {
          l.setExtras(
              item.getExtras().stream()
                  .map(
                      e -> {
                        CafeQrCashierOrderResponse.Extra extra = new CafeQrCashierOrderResponse.Extra();
                        extra.setName(e.getName());
                        extra.setPrice(e.getPrice());
                        return extra;
                      })
                  .toList());
        }
        lines.add(l);
      }
      r.setLines(lines);
      BigDecimal paid = CafeQrOrderService.paidOf(o);
      r.setAmount(amount);
      r.setPaid(paid);
      r.setPaidBreakdown(paidBreakdown(o));
      // A rejected order owes back what is still held; an open one is amount − paid.
      r.setBalance(o.getStatus() == CafeTableOrderStatus.REJECTED ? paid.negate() : amount.subtract(paid));
      r.setHoldState(holdState(o, live));
      r.setRejectReason(o.getRejectReason());
      r.setCreatedAt(o.getCreatedAt());
      r.setPaidClaimedAt(o.getPaidClaimedAt());
      o.getPayments().stream()
          .filter(p -> p.getConfirmedAt() != null)
          .max(Comparator.comparing(CafeTableOrder.Payment::getConfirmedAt))
          .ifPresent(p -> {
            r.setLastPaymentMode(p.getMode());
            r.setLastPaidAt(p.getConfirmedAt());
          });
      String billId = o.getPurchaseId();
      r.setPurchaseId(billId);
      r.setDeliveredAt(o.getDeliveredAt());
      Purchase completed = billId == null ? null : billed.get(billId);
      r.setBilled(completed != null);
      r.setInvoiceNo(completed == null ? null : completed.getInvoiceNo());
      // Retry KOT also finishes a bill that did not complete.
      r.setKotPending(isKotPending(o) || (o.getStatus() == CafeTableOrderStatus.SENT && o.isBillDue()));
      r.setSoldOut(o.isSoldOut());
      if (o.getVoucher() != null) {
        r.setVoucherCode(o.getVoucher().getCode());
        r.setVoucherDiscount(o.getVoucher().getDiscount());
      }
      out.add(r);
    }
    return out;
  }

  /** The paid table bill outranks the one the order was sent on, which a merge may have cancelled. */
  private static String billIdOf(CafeTableOrder order) {
    return order.getSettledBillId() != null ? order.getSettledBillId() : order.getPurchaseId();
  }

  /** One read for all the bills, ids and invoice numbers only: every open screen asks this every few seconds. */
  private Map<String, Purchase> billedBills(String shopId, List<CafeTableOrder> list) {
    List<String> ids = list.stream().map(CafeQrCashierService::billIdOf).filter(Objects::nonNull).distinct().toList();
    if (ids.isEmpty()) {
      return Map.of();
    }
    Query completed =
        Query.query(
            Criteria.where("_id").in(ids).and("shopId").is(shopId).and("status").is(PurchaseStatus.COMPLETED));
    completed.fields().include("_id", "invoiceNo");
    return mongoTemplate.find(completed, Purchase.class).stream()
        .collect(Collectors.toMap(Purchase::getId, p -> p));
  }

  private boolean isBilled(String shopId, CafeTableOrder order) {
    return billIdOf(order) != null
        && purchases.findById(billIdOf(order))
            .filter(p -> shopId.equals(p.getShopId()) && p.getStatus() == PurchaseStatus.COMPLETED)
            .isPresent();
  }

  private static String holdState(CafeTableOrder o, Map<String, Set<String>> live) {
    List<String> lots = CafeQrOrderService.heldLots(o);
    if (lots.isEmpty() || o.getStatus() == CafeTableOrderStatus.REJECTED || o.getStatus() == CafeTableOrderStatus.SENT) {
      return "none";
    }
    for (String lot : lots) {
      if (!live.getOrDefault(lot, Set.of()).contains(o.getId())) {
        return "expired";
      }
    }
    return "live";
  }

  private CafeTableOrder requireEditable(String shopId, String orderId) {
    requireShop(shopId);
    CafeTableOrder order = orders.findByIdAndShopId(orderId, shopId).orElseThrow(() -> notFound(orderId));
    if (!EDITABLE.contains(order.getStatus())) {
      throw new ValidationException("This order is already " + order.getStatus().name().toLowerCase().replace('_', ' '));
    }
    return order;
  }

  private CafeTableGroup openGroup(String shopId, String groupId) {
    CafeTableGroup group =
        groups.findByIdAndShopId(groupId, shopId).orElseThrow(() -> new ResourceNotFoundException("Session", "id", groupId));
    if (group.getStatus() != CafeTableGroupStatus.OPEN) {
      throw sessionClosed();
    }
    return group;
  }

  /**
   * An open session, or one its payment closed while its food is still out: such a party keeps the
   * table until Served, and Free table must still end it (cafe-dine-in-ux G2).
   */
  private CafeTableGroup freeableGroup(String shopId, String groupId) {
    CafeTableGroup group =
        groups.findByIdAndShopId(groupId, shopId).orElseThrow(() -> new ResourceNotFoundException("Session", "id", groupId));
    if (group.getStatus() != CafeTableGroupStatus.OPEN && CafeTableOccupancy.isFreedByHand(group)) {
      throw sessionClosed();
    }
    return group;
  }

  /** A session to put orders or lines into: its bill must not be settled or cancelled either. */
  private CafeTableGroup targetGroup(String shopId, String groupId) {
    CafeTableGroup group = openGroup(shopId, groupId);
    if (CafeTableOccupancy.hasEnded(group, billOf(group))) {
      throw sessionClosed();
    }
    return group;
  }

  private Purchase billOf(CafeTableGroup group) {
    return group.getPurchaseId() == null ? null : purchases.findById(group.getPurchaseId()).orElse(null);
  }

  private static ValidationException sessionClosed() {
    return new ValidationException("That session is already closed");
  }

  private static BigDecimal money(BigDecimal amount) {
    if (amount == null || amount.signum() <= 0 || amount.scale() > 2 && amount.stripTrailingZeros().scale() > 2) {
      throw new ValidationException("Enter an amount above zero (paise at most)");
    }
    return amount.setScale(2, RoundingMode.HALF_UP);
  }

  /** One leg, or Cash plus one other mode; the old single mode / amount shape is one leg. */
  private static List<CafeTableOrder.Payment> paymentLegs(CafeQrPaymentRequest request) {
    List<CafeQrPaymentRequest.Leg> raw = request.getLegs();
    if (raw == null || raw.isEmpty()) {
      CafeQrPaymentRequest.Leg single = new CafeQrPaymentRequest.Leg();
      single.setMode(request.getMode());
      single.setAmount(request.getAmount());
      raw = List.of(single);
    }
    if (raw.size() > 2) {
      throw new ValidationException("A payment has at most two parts: cash and one other");
    }
    List<CafeTableOrder.Payment> legs = new ArrayList<>();
    for (CafeQrPaymentRequest.Leg in : raw) {
      CafeTableOrder.Payment p = new CafeTableOrder.Payment();
      p.setMode(mode(in.getMode()));
      p.setAmount(money(in.getAmount()));
      legs.add(p);
    }
    if (legs.size() == 2
        && legs.stream().filter(p -> "CASH".equals(p.getMode())).count() != 1) {
      throw new ValidationException("A split payment is cash plus one other mode");
    }
    return legs;
  }

  /**
   * Payments minus refunds per mode. A mode refunded beyond what it took (paid UPI, handed back
   * cash) shows 0, and its shortfall comes off the other modes, largest first, so the parts are
   * never negative and always sum to what was paid.
   */
  static List<CafeQrCashierOrderResponse.PaidPart> paidBreakdown(CafeTableOrder order) {
    Map<String, BigDecimal> net = new TreeMap<>(Comparator.comparingInt(PAYMENT_MODE_ORDER::indexOf));
    // A row saved without a mode (never written by addPayment, which requires one) still counts.
    order.getPayments().forEach(p -> net.merge(modeKey(p.getMode()), p.getAmount(), BigDecimal::add));
    order.getRefunds().forEach(r -> net.merge(modeKey(r.getMode()), r.getAmount().negate(), BigDecimal::add));
    BigDecimal shortfall = BigDecimal.ZERO;
    for (Map.Entry<String, BigDecimal> e : net.entrySet()) {
      if (e.getValue().signum() < 0) {
        shortfall = shortfall.add(e.getValue().negate());
        e.setValue(BigDecimal.ZERO);
      }
    }
    List<Map.Entry<String, BigDecimal>> largestFirst = new ArrayList<>(net.entrySet());
    largestFirst.sort(Map.Entry.<String, BigDecimal>comparingByValue().reversed());
    for (Map.Entry<String, BigDecimal> e : largestFirst) {
      BigDecimal take = shortfall.min(e.getValue());
      e.setValue(e.getValue().subtract(take));
      shortfall = shortfall.subtract(take);
    }
    List<CafeQrCashierOrderResponse.PaidPart> out = new ArrayList<>();
    net.forEach(
        (mode, amount) -> {
          if (amount.signum() > 0) {
            CafeQrCashierOrderResponse.PaidPart part = new CafeQrCashierOrderResponse.PaidPart();
            part.setMode(mode);
            part.setAmount(amount.setScale(2, RoundingMode.HALF_UP));
            out.add(part);
          }
        });
    return out;
  }

  private static String modeKey(String mode) {
    return mode == null ? "OTHER" : mode;
  }

  private static String mode(String raw) {
    String mode = raw == null ? "" : raw.trim().toUpperCase();
    if (!PAYMENT_MODES.contains(mode)) {
      throw new ValidationException("Payment mode must be one of " + PAYMENT_MODES);
    }
    return mode;
  }

  private static void requireShop(String shopId) {
    if (!StringUtils.hasText(shopId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Shop not selected or user not authenticated");
    }
  }

  private static ResourceNotFoundException notFound(String id) {
    return new ResourceNotFoundException("Order", "id", id);
  }
}
