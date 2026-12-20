package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.kot.CafeKotTicket;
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
import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.AddToCartRequest;
import com.inventory.product.rest.dto.request.CafeQrCashierActionRequest;
import com.inventory.product.rest.dto.request.CafeQrPaymentRequest;
import com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest;
import com.inventory.product.rest.dto.response.CafeQrCashierOrderResponse;
import com.inventory.product.rest.dto.response.CafeQrGroupResponse;
import com.inventory.product.rest.dto.response.CafeQrKotResponse;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.PurchaseTargetedWriter;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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

  static final Set<String> PAYMENT_MODES = Set.of("CASH", "UPI", "BANK", "CARD");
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
  private final PurchaseMapper purchaseMapper;
  private final MongoTemplate mongoTemplate;
  private final CafeStockHoldService holds;
  private final CafeQrOrderService orderService;
  private final CheckoutService checkout;
  private final QuotationCreateOrchestrator tokens;
  private final CustomerDirectory customers;
  private final CafeKotService kot;

  public CafeQrCashierService(
      CafeTableOrderRepository orders,
      CafeTableGroupRepository groups,
      CafeTableRepository tables,
      CafeQrSettingsRepository settingsRepository,
      PurchaseRepository purchases,
      PurchaseTargetedWriter writer,
      PurchaseMapper purchaseMapper,
      MongoTemplate mongoTemplate,
      CafeStockHoldService holds,
      CafeQrOrderService orderService,
      CheckoutService checkout,
      QuotationCreateOrchestrator tokens,
      CustomerDirectory customers,
      CafeKotService kot) {
    this.orders = orders;
    this.groups = groups;
    this.tables = tables;
    this.settingsRepository = settingsRepository;
    this.purchases = purchases;
    this.writer = writer;
    this.purchaseMapper = purchaseMapper;
    this.mongoTemplate = mongoTemplate;
    this.holds = holds;
    this.orderService = orderService;
    this.checkout = checkout;
    this.tokens = tokens;
    this.customers = customers;
    this.kot = kot;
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
    Instant since = Instant.now().minus(java.time.Duration.ofDays(7));
    for (CafeTableOrder rejected :
        orders.findByShopIdAndStatusAndUpdatedAtAfter(shopId, CafeTableOrderStatus.REJECTED, since)) {
      if (CafeQrOrderService.paidOf(rejected).signum() > 0) {
        list.add(rejected);
      }
    }
    return respond(shopId, list);
  }

  /** Open sessions, for choosing where to move an order or merge a session. */
  public List<CafeQrGroupResponse> openGroups(String shopId) {
    requireShop(shopId);
    Map<String, String> tableNames = new HashMap<>();
    tables.findByShopIdOrderBySortOrderAscNameKeyAsc(shopId).forEach(t -> tableNames.put(t.getId(), t.getName()));
    List<CafeQrGroupResponse> out = new ArrayList<>();
    for (CafeTableGroup g : groups.findByShopIdAndStatus(shopId, CafeTableGroupStatus.OPEN)) {
      CafeQrGroupResponse r = new CafeQrGroupResponse();
      r.setId(g.getId());
      r.setTableId(g.getTableId());
      r.setTableName(tableNames.get(g.getTableId()));
      r.setCustomerName(g.getCustomerName());
      r.setCustomerPhone(g.getCustomerPhone());
      r.setPurchaseId(g.getPurchaseId());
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
    // Takes the new quantities (replacing this order's own entries) and fails, changing nothing
    // about the order, when stock has gone.
    orderService.claimAll(shopId, order.getId(), after, new ArrayList<>(), CafeHoldPolicy.keptUntil(Instant.now()));
    for (String lot : before.keySet()) {
      if (!after.containsKey(lot)) {
        holds.release(shopId, lot, order.getId());
      }
    }
    order.setItems(items);
    settle(order, timing(shopId));
    return save(shopId, order);
  }

  public CafeQrCashierOrderResponse addPayment(
      String shopId, String userId, String orderId, CafeQrPaymentRequest request) {
    CafeTableOrder order = requireEditable(shopId, orderId);
    BigDecimal amount = money(request.getAmount());
    String mode = mode(request.getMode());
    keepHolds(order);
    CafeTableOrder.Payment payment = new CafeTableOrder.Payment();
    payment.setMode(mode);
    payment.setAmount(amount);
    payment.setConfirmedBy(userId);
    payment.setConfirmedAt(Instant.now());
    order.getPayments().add(payment);
    settle(order, timing(shopId));
    return save(shopId, order);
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
    order.getRefunds().add(refund);
    if (EDITABLE.contains(order.getStatus())) {
      settle(order, timing(shopId));
    }
    return save(shopId, order);
  }

  public CafeQrCashierOrderResponse reject(
      String shopId, String userId, String orderId, String reason) {
    CafeTableOrder order = requireEditable(shopId, orderId);
    order.setStatus(CafeTableOrderStatus.REJECTED);
    order.setRejectReason(StringUtils.hasText(reason) ? reason.trim() : null);
    order.setRejectedBy(userId);
    order.setRejectedAt(Instant.now());
    CafeQrCashierOrderResponse out = save(shopId, order);
    releaseHolds(order);
    return out;
  }

  public CafeQrCashierOrderResponse move(String shopId, String orderId, String targetGroupId) {
    CafeTableOrder order = requireEditable(shopId, orderId);
    CafeTableGroup target = openGroup(shopId, targetGroupId);
    if (!target.getTableId().equals(order.getTableId())) {
      throw new ValidationException("An order can only move to a session at the same table");
    }
    order.setGroupId(target.getId());
    order.setCustomerName(target.getCustomerName());
    order.setCustomerPhone(target.getCustomerPhone());
    return save(shopId, order);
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
    CafeTableGroup target = openGroup(shopId, targetId);
    if (!source.getTableId().equals(target.getTableId())) {
      throw new ValidationException("Sessions can only be merged at the same table");
    }
    if (source.getPurchaseId() != null) {
      // Link the source bill to the target only if the target still has none (a first press may be racing).
      CafeTableGroup linked =
          mongoTemplate.findAndModify(
              Query.query(
                  Criteria.where("_id").is(target.getId())
                      .orOperator(Criteria.where("purchaseId").is(null), Criteria.where("purchaseId").exists(false))),
              new Update().set("purchaseId", source.getPurchaseId()),
              FindAndModifyOptions.options().returnNew(true),
              CafeTableGroup.class);
      if (linked != null) {
        mongoTemplate.updateFirst(
            Query.query(Criteria.where("_id").is(source.getPurchaseId()).and("shopId").is(shopId)),
            new Update().set("cafeTableGroupId", target.getId()),
            Purchase.class);
      } else {
        String targetBill = groups.findById(target.getId()).orElseThrow().getPurchaseId();
        moveBillLines(shopId, source.getPurchaseId(), targetBill);
      }
    }
    for (CafeTableOrder o : orders.findByGroupId(source.getId())) {
      o.setGroupId(target.getId());
      o.setCustomerName(target.getCustomerName());
      o.setCustomerPhone(target.getCustomerPhone());
      saveRaw(o);
    }
    closeGroupRaw(source.getId(), "MERGED:" + target.getId());
  }

  /** Ends a session: its still-waiting orders are rejected and their holds released; its bill is untouched. */
  public void closeGroup(String shopId, String userId, String groupId) {
    CafeTableGroup group = openGroup(shopId, groupId);
    // Close first: a guest order placed meanwhile is refused, so none slips in after the sweep below.
    closeGroupRaw(group.getId(), "CASHIER");
    for (CafeTableOrder o : orders.findByGroupId(group.getId())) {
      if (EDITABLE.contains(o.getStatus())) {
        o.setStatus(CafeTableOrderStatus.REJECTED);
        o.setRejectReason("Session closed");
        o.setRejectedBy(userId);
        o.setRejectedAt(Instant.now());
        try {
          saveRaw(o);
          releaseHolds(o);
        } catch (OptimisticLockingFailureException e) {
          // The cashier or guest touched it a moment ago; the screen shows it again and the cashier rejects it.
          log.warn("Order {} changed while closing group {}", o.getId(), group.getId());
        }
      }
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
      // A settled bill would strand the order in SENT: refuse before spending the claim.
      CafeTableGroup g = groups.findByIdAndShopId(order.getGroupId(), shopId).orElseThrow(() -> notFound(orderId));
      if (g.getPurchaseId() != null) {
        openBill(shopId, g.getPurchaseId());
      }
      keepHolds(order);
      CafeTableOrder claimed =
          mongoTemplate.findAndModify(
              Query.query(
                  Criteria.where("_id").is(order.getId())
                      .and("shopId").is(shopId)
                      .and("status").is(CafeTableOrderStatus.READY)),
              new Update()
                  .set("status", CafeTableOrderStatus.SENT)
                  .set("punchId", UUID.randomUUID().toString())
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
    Purchase bill = ensureBill(shopId, userId, group, order);
    appendLines(shopId, bill.getId(), order);
    releaseHolds(order);
    List<CafeKotTicket> tickets = kot.punch(shopId, userId, bill.getId(), "qr-" + order.getPunchId());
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

  private Purchase ensureBill(String shopId, String userId, CafeTableGroup group, CafeTableOrder order) {
    if (group.getPurchaseId() != null) {
      return openBill(shopId, group.getPurchaseId());
    }
    AddToCartRequest request = new AddToCartRequest();
    request.setBusinessType("cafe");
    String customerId = customerFor(shopId, group);
    Purchase bill =
        purchaseMapper.toPurchaseForCart(
            request, new ArrayList<>(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            shopId, userId, customerId, BillingMode.REGULAR);
    bill.setDocumentType(DocumentType.SALE);
    bill.setTableLabel(order.getTableName());
    bill.setCafeTableGroupId(group.getId());
    bill.setCustomerName(group.getCustomerName());
    tokens.allocateTokenForNewQuotation(shopId, "cafe").ifPresent(bill::setTokenNo);
    checkout.applyCartTotals(bill, new ArrayList<>(), BillingMode.REGULAR);
    bill = purchases.save(bill);
    // Two first presses at once: only one write sets the bill on the group; the loser drops its own.
    CafeTableGroup won =
        mongoTemplate.findAndModify(
            Query.query(
                Criteria.where("_id").is(group.getId())
                    .orOperator(Criteria.where("purchaseId").is(null), Criteria.where("purchaseId").exists(false))),
            new Update().set("purchaseId", bill.getId()),
            FindAndModifyOptions.options().returnNew(true),
            CafeTableGroup.class);
    if (won == null) {
      purchases.deleteById(bill.getId());
      CafeTableGroup current = groups.findById(group.getId()).orElseThrow();
      return openBill(shopId, current.getPurchaseId());
    }
    return bill;
  }

  private Purchase openBill(String shopId, String purchaseId) {
    Purchase bill =
        purchases.findById(purchaseId).filter(p -> shopId.equals(p.getShopId())).orElseThrow(() -> notFound(purchaseId));
    if (bill.getStatus() != PurchaseStatus.CREATED && bill.getStatus() != PurchaseStatus.PENDING) {
      throw new ValidationException(
          "This table's bill is already settled. Close the session; the guest scans again to order.");
    }
    return bill;
  }

  /** Puts the order's lines on the bill once; a repeat finds them by their line refs and does nothing. */
  private void appendLines(String shopId, String billId, CafeTableOrder order) {
    Purchase bill = openBill(shopId, billId);
    String prefix = "qr:" + order.getId() + ":";
    List<PurchaseItem> existing = bill.getItems() == null ? new ArrayList<>() : bill.getItems();
    Document before = writer.snapshot(bill);
    // A repeat adds nothing but still rewrites the totals: the first try may have died after the lines.
    if (existing.stream().noneMatch(i -> i.getLineRef() != null && i.getLineRef().startsWith(prefix))) {
      int n = 0;
      for (PurchaseItem item : order.getItems()) {
        item.setLineRef(prefix + n++);
        existing.add(item);
      }
    }
    checkout.applyCartTotals(bill, existing, BillingMode.REGULAR);
    bill.setUpdatedAt(Instant.now());
    if (writer.writeCart(shopId, bill, before) == PurchaseTargetedWriter.CartWrite.UNADDRESSABLE) {
      throw new BaseException(ErrorCode.BILL_NOT_OPEN, "The table's bill could not be updated. Try again.");
    }
  }

  private void moveBillLines(String shopId, String fromId, String toId) {
    Purchase from = openBill(shopId, fromId);
    Purchase to = openBill(shopId, toId);
    Document before = writer.snapshot(to);
    List<PurchaseItem> merged = to.getItems() == null ? new ArrayList<>() : to.getItems();
    Set<String> have = new HashSet<>();
    merged.forEach(i -> have.add(i.getLineRef()));
    for (PurchaseItem item : from.getItems() == null ? List.<PurchaseItem>of() : from.getItems()) {
      if (item.getLineRef() == null || have.add(item.getLineRef())) {
        merged.add(item);
      }
    }
    checkout.applyCartTotals(to, merged, BillingMode.REGULAR);
    to.setUpdatedAt(Instant.now());
    if (writer.writeCart(shopId, to, before) == PurchaseTargetedWriter.CartWrite.UNADDRESSABLE) {
      throw new BaseException(ErrorCode.BILL_NOT_OPEN, "The bills could not be merged. Try again.");
    }
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(fromId)),
        new Update().set("status", PurchaseStatus.CANCELLED).set("updatedAt", Instant.now()),
        Purchase.class);
  }

  /** The shop customer for this guest: matched by phone, else made now that the cashier took the order. */
  private String customerFor(String shopId, CafeTableGroup group) {
    try {
      return customers.findOrCreate(shopId, group.getCustomerName(), group.getCustomerPhone()).id();
    } catch (RuntimeException e) {
      // The order matters more than the customer record; the bill still carries the name.
      log.warn("Could not link a customer for QR group {} in shop {}", group.getId(), shopId, e);
      return null;
    }
  }

  // ------------------------------------------------------------------ helpers

  /** Re-takes the order's holds (replacing its own entries) and keeps them to the end of the business day. */
  private void keepHolds(CafeTableOrder order) {
    Map<String, Integer> wanted = CafeQrOrderService.wantedByLot(order.getItems());
    orderService.claimAll(order.getShopId(), order.getId(), wanted, new ArrayList<>(), CafeHoldPolicy.keptUntil(Instant.now()));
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
    if (timing == CafePaymentTiming.PAY_LAST) {
      order.setStatus(CafeTableOrderStatus.READY);
      return;
    }
    BigDecimal balance = orderService.amountOf(order).subtract(CafeQrOrderService.paidOf(order));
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
    order.setUpdatedAt(Instant.now());
    try {
      CafeTableOrder saved = orders.save(order);
      return respond(shopId, List.of(saved)).get(0);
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
    Map<String, CustomerDirectory.Match> matched = new HashMap<>();
    for (String phone : phones) {
      customers.findByPhone(shopId, phone).ifPresent(c -> matched.put(phone, c));
    }
    Map<String, String> tableIds = new HashMap<>();
    List<CafeQrCashierOrderResponse> out = new ArrayList<>();
    for (CafeTableOrder o : list) {
      CafeQrCashierOrderResponse r = new CafeQrCashierOrderResponse();
      r.setId(o.getId());
      r.setOrderNo(o.getOrderNo());
      r.setTableId(o.getTableId());
      r.setTableName(o.getTableName());
      r.setGroupId(o.getGroupId());
      r.setStatus(o.getStatus());
      r.setCustomerName(o.getCustomerName());
      r.setCustomerPhone(o.getCustomerPhone());
      CustomerDirectory.Match c = matched.get(o.getCustomerPhone());
      if (c != null) {
        r.setExistingCustomerId(c.id());
        r.setExistingCustomerName(c.name());
      }
      List<CafeQrCashierOrderResponse.Line> lines = new ArrayList<>();
      for (PurchaseItem item : o.getItems()) {
        CafeQrCashierOrderResponse.Line l = new CafeQrCashierOrderResponse.Line();
        l.setSellableRef(item.getSellableRef());
        l.setName(item.getName());
        l.setQuantity(item.getBaseQuantity() == null ? 0 : item.getBaseQuantity());
        l.setUnitPrice(item.getPriceToRetail());
        l.setNote(item.getNote());
        lines.add(l);
      }
      r.setLines(lines);
      BigDecimal amount = orderService.amountOf(o);
      BigDecimal paid = CafeQrOrderService.paidOf(o);
      r.setAmount(amount);
      r.setPaid(paid);
      // A rejected order owes back what is still held; an open one is amount − paid.
      r.setBalance(o.getStatus() == CafeTableOrderStatus.REJECTED ? paid.negate() : amount.subtract(paid));
      r.setHoldState(holdState(o, live));
      r.setRejectReason(o.getRejectReason());
      r.setCreatedAt(o.getCreatedAt());
      r.setPaidClaimedAt(o.getPaidClaimedAt());
      r.setPurchaseId(o.getPurchaseId());
      out.add(r);
    }
    return out;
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
      throw new ValidationException("That session is already closed");
    }
    return group;
  }

  private static BigDecimal money(BigDecimal amount) {
    if (amount == null || amount.signum() <= 0 || amount.scale() > 2 && amount.stripTrailingZeros().scale() > 2) {
      throw new ValidationException("Enter an amount above zero (paise at most)");
    }
    return amount.setScale(2, RoundingMode.HALF_UP);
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
