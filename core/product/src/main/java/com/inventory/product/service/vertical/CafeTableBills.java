package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.api.Entitlements;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.AddToCartRequest;
import com.inventory.product.rest.dto.request.CreateQuotationRequest;
import com.inventory.product.rest.dto.response.AddToCartResponse;
import com.inventory.product.service.CheckoutService;
import com.inventory.product.service.PurchaseCustomerRequests;
import com.inventory.product.service.QuotationService;
import com.inventory.product.service.QuotationService.BillCustomer;
import com.inventory.product.service.vertical.CafeTableOccupancy.Session;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * A table session's one shared bill: the counter opens it here, and so does the first Print KOT.
 *
 * <p>Never {@code @Transactional}: a lost {@link CafeTableClaim} must answer false, not abort.
 */
@Service
@Slf4j
public class CafeTableBills {

  private final CafeTableRepository tables;
  private final CafeTableGroupRepository groups;
  private final CafeQrSettingsRepository settings;
  private final PurchaseRepository purchases;
  private final PurchaseMapper purchaseMapper;
  private final MongoTemplate mongoTemplate;
  private final CafeTableOccupancy occupancy;
  private final CafeTableClaim claim;
  private final CheckoutService checkout;
  private final QuotationService quotations;
  private final QuotationCreateOrchestrator tokens;
  private final CustomerDirectory customers;
  private final Entitlements entitlements;
  private final CafeTablePrepaid prepaid;

  public CafeTableBills(
      CafeTableRepository tables,
      CafeTableGroupRepository groups,
      CafeQrSettingsRepository settings,
      PurchaseRepository purchases,
      PurchaseMapper purchaseMapper,
      MongoTemplate mongoTemplate,
      CafeTableOccupancy occupancy,
      CafeTableClaim claim,
      CheckoutService checkout,
      QuotationService quotations,
      QuotationCreateOrchestrator tokens,
      CustomerDirectory customers,
      Entitlements entitlements,
      CafeTablePrepaid prepaid) {
    this.tables = tables;
    this.groups = groups;
    this.settings = settings;
    this.purchases = purchases;
    this.purchaseMapper = purchaseMapper;
    this.mongoTemplate = mongoTemplate;
    this.occupancy = occupancy;
    this.claim = claim;
    this.checkout = checkout;
    this.quotations = quotations;
    this.tokens = tokens;
    this.customers = customers;
    this.entitlements = entitlements;
    this.prepaid = prepaid;
  }

  /**
   * The bill a cashier sells on for {@code request.cafeTableId}: a new session's, or, when the table
   * takes one customer and has one, that session's. Details in the request are for a new session only.
   */
  public AddToCartResponse open(String shopId, String userId, CreateQuotationRequest request) {
    if (!StringUtils.hasText(shopId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Shop not selected or user not authenticated");
    }
    entitlements.requireFeature(shopId, PlanFeature.CAFE_QR_ORDERING);
    String tableId = request.getCafeTableId().trim();
    CafeTable table =
        tables.findByIdAndShopId(tableId, shopId)
            .orElseThrow(() -> new ResourceNotFoundException("Table", "id", tableId));
    if (!table.isActive()) {
      throw new ValidationException("Table " + table.getName() + " is disabled. Enable it to open a bill.");
    }
    if (table.isShopQr()) {
      throw new ValidationException("Pick a table to open a bill, or use the Counter.");
    }
    boolean oneCustomer =
        !settings.findById(shopId).map(CafeQrSettings::allowsMultipleCustomers).orElse(true);
    Instant now = Instant.now();
    // After the table was read: a session that ends in between leaves a claim tryClaim still sees.
    List<Session> holding = occupancy.holding(shopId, tableId);
    List<Session> empty =
        oneCustomer && !holding.isEmpty() ? List.of() : emptyBills(shopId, tableId, holding);
    String newGroupId = ObjectId.get().toHexString();
    Session current = oneCustomer ? sessionAt(table, holding, empty, newGroupId, now) : null;
    Purchase bill;
    if (current == null) {
      bill = openSession(table, newGroupId, userId, request, empty, oneCustomer, now);
    } else if (hasOpenBillWithItems(current)) {
      // Its session may not name it, and a second bill would then be made.
      bill = current.bill();
    } else {
      bill = ensureTableBill(shopId, userId, current.group(), table.getName());
    }
    return quotations.getQuotation(bill.getId(), userId, shopId);
  }

  private static boolean hasOpenBillWithItems(Session session) {
    Purchase bill = session.bill();
    return bill != null
        && (bill.getStatus() == PurchaseStatus.CREATED || bill.getStatus() == PurchaseStatus.PENDING)
        && bill.getItems() != null
        && !bill.getItems().isEmpty();
  }

  /** The session that has the table, or null when it is now claimed for {@code newGroupId}. */
  private Session sessionAt(
      CafeTable table, List<Session> holding, List<Session> empty, String newGroupId, Instant now) {
    if (!holding.isEmpty()) {
      // A party that paid and is still eating keeps the table but takes no new bill (G1, G2).
      Session held =
          holding.stream()
              .filter(h -> !CafeTableOccupancy.isPaidNotServed(h, now))
              .findFirst()
              .orElseThrow(
                  () ->
                      new ValidationException(
                          "Table "
                              + table.getName()
                              + " is paid and its food is not marked served. Mark it Served or Free table first."));
      // Its orders may stop holding before the first item is added; losing this claim is harmless.
      claim.tryClaim(table, held.group().getId(), now);
      return held;
    }
    for (Session s : empty) {
      // Emptied a moment ago, perhaps to enter it again: its claim may be old by now.
      if (!isOld(s.bill(), now)
          && s.bill().getId().equals(s.group().getPurchaseId())
          && s.group().getStatus() == CafeTableGroupStatus.OPEN
          && claim.tryClaim(table, s.group().getId(), now)) {
        return s;
      }
    }
    if (claim.tryClaim(table, newGroupId, now)) {
      return null;
    }
    CafeTableGroup group = claim.awaitSession(table.getId());
    Purchase bill =
        group.getPurchaseId() == null ? null : purchases.findById(group.getPurchaseId()).orElse(null);
    // Renewed before a bill is attached, or its opener failing now could remove the session under it.
    if (CafeTableOccupancy.hasEnded(group, bill)
        || !claim.renew(table.getId(), group.getId(), Instant.now())) {
      throw CafeTableClaim.beingOpened();
    }
    return new Session(group, bill, List.of());
  }

  private Purchase openSession(
      CafeTable table,
      String newGroupId,
      String userId,
      CreateQuotationRequest request,
      List<Session> empty,
      boolean claimed,
      Instant claimedAt) {
    String shopId = table.getShopId();
    try {
      retireOld(shopId, empty, claimedAt);
      BillCustomer customer = quotations.customerOf(shopId, request);
      CafeTableGroup group =
          groups.save(
              CafeQrOrderService.newGroup(
                  table,
                  newGroupId,
                  PurchaseCustomerRequests.sanitizedDisplayName(request.getCustomerName()),
                  StringUtils.hasText(request.getCustomerPhone()) ? request.getCustomerPhone().trim() : null,
                  claimedAt));
      Purchase bill = newBill(shopId, userId, group, table.getName(), customer.id());
      bill.setCustomerName(customer.name());
      return saveAsTableBill(shopId, group, bill);
    } catch (RuntimeException e) {
      // Someone may have joined it since; then it is theirs too and stays.
      if (!claimed || claim.releaseUnjoined(table.getId(), newGroupId, claimedAt)) {
        groups.deleteById(newGroupId);
        // A bill saved but not linked would stay in every cashier's list.
        mongoTemplate.remove(
            Query.query(
                Criteria.where("shopId").is(shopId)
                    .and("status").is(PurchaseStatus.CREATED)
                    .and("cafeTableGroupId").is(newGroupId)),
            Purchase.class);
      }
      throw e;
    }
  }

  // ------------------------------------------------------------------ old empty bills

  /** Open shared bills at the table with nothing on them, except those of sessions that hold it. */
  private List<Session> emptyBills(String shopId, String tableId, List<Session> holding) {
    Set<String> held = holding.stream().map(s -> s.group().getId()).collect(Collectors.toSet());
    List<Purchase> empty =
        purchases.findByShopIdAndStatusAndCafeTableGroupIdNotNull(shopId, PurchaseStatus.CREATED).stream()
            .filter(b -> b.getCafeTableOrderId() == null)
            .filter(b -> b.getItems() == null || b.getItems().isEmpty())
            .filter(b -> !held.contains(b.getCafeTableGroupId()))
            .toList();
    if (empty.isEmpty()) {
      return List.of();
    }
    Map<String, CafeTableGroup> atTable = new HashMap<>();
    groups.findAllById(empty.stream().map(Purchase::getCafeTableGroupId).collect(Collectors.toSet()))
        .forEach(g -> {
          if (shopId.equals(g.getShopId()) && tableId.equals(g.getTableId())) {
            atTable.put(g.getId(), g);
          }
        });
    return empty.stream()
        .filter(b -> atTable.containsKey(b.getCafeTableGroupId()))
        .map(b -> new Session(atTable.get(b.getCafeTableGroupId()), b, List.of()))
        .toList();
  }

  /** By {@code updatedAt}, which every cart write sets: an old bill may have been emptied just now. */
  private static boolean isOld(Purchase bill, Instant now) {
    return bill.getUpdatedAt() != null
        && bill.getUpdatedAt().isBefore(now.minus(CafeTableClaim.CLAIM_GRACE));
  }

  /**
   * Cancels what the last party left empty, and ends its session. The conditions are in the write
   * too: a cashier may have added an item since the bill was read. A session with orders only loses
   * the bill: its guests can still order, and Undo Delivered must hold the table again. A bill with
   * a guest's money on it stays for the cashier to hand back, as cancelling it by hand would ask.
   */
  private void retireOld(String shopId, List<Session> empty, Instant now) {
    List<Session> old = empty.stream().filter(s -> isOld(s.bill(), now)).toList();
    Map<String, CafeTablePrepaid.Legs> paid =
        prepaid.forGroups(old.stream().map(s -> s.group().getId()).toList());
    for (Session s : old) {
      if (paid.get(s.group().getId()).total().signum() > 0) {
        continue;
      }
      String billId = s.bill().getId();
      boolean cancelled =
          mongoTemplate
                  .updateFirst(
                      Query.query(
                          Criteria.where("_id").is(billId)
                              .and("shopId").is(shopId)
                              .and("status").is(PurchaseStatus.CREATED)
                              .and("items.0").exists(false)
                              .and("updatedAt").lt(now.minus(CafeTableClaim.CLAIM_GRACE))),
                      new Update().set("status", PurchaseStatus.CANCELLED).set("updatedAt", now),
                      Purchase.class)
                  .getMatchedCount()
              == 1;
      if (cancelled) {
        String groupId = s.group().getId();
        boolean hasOrders =
            mongoTemplate.exists(Query.query(Criteria.where("groupId").is(groupId)), CafeTableOrder.class);
        mongoTemplate.updateFirst(
            Query.query(Criteria.where("_id").is(groupId).and("purchaseId").is(billId)),
            hasOrders
                ? new Update().unset("purchaseId")
                : new Update()
                    .set("status", CafeTableGroupStatus.CLOSED)
                    .set("closedReason", CafeTableSessionEnd.CANCELLED),
            CafeTableGroup.class);
      }
    }
  }

  // ------------------------------------------------------------------ the shared bill

  /** The session's shared bill, made if it has none. Nothing else makes one. */
  public Purchase ensureTableBill(
      String shopId, String userId, CafeTableGroup group, String tableName) {
    if (group.getPurchaseId() != null) {
      return openBill(shopId, group.getPurchaseId());
    }
    return saveAsTableBill(shopId, group, newBill(shopId, userId, group, tableName));
  }

  private Purchase saveAsTableBill(String shopId, CafeTableGroup group, Purchase unsaved) {
    Purchase bill = purchases.save(unsaved);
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
      CafeTableGroup current = groups.findById(group.getId()).orElseThrow(CafeTableClaim::beingOpened);
      return openBill(shopId, current.getPurchaseId());
    }
    return bill;
  }

  /** An unsaved, empty bill of this session. */
  Purchase newBill(String shopId, String userId, CafeTableGroup group, String tableName) {
    return newBill(shopId, userId, group, tableName, customerFor(shopId, group));
  }

  private Purchase newBill(
      String shopId, String userId, CafeTableGroup group, String tableName, String customerId) {
    AddToCartRequest request = new AddToCartRequest();
    request.setBusinessType("cafe");
    Purchase bill =
        purchaseMapper.toPurchaseForCart(
            request, new ArrayList<>(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            shopId, userId, customerId, BillingMode.REGULAR);
    bill.setDocumentType(DocumentType.SALE);
    bill.setCafeTableGroupId(group.getId());
    bill.setCustomerName(group.getCustomerName());
    // A Shop QR guest keeps the token they were given (cafe Shop QR): one number on phone, ticket and bill.
    if (StringUtils.hasText(group.getTokenNo())) {
      bill.setTokenNo(group.getTokenNo());
      bill.setTableLabel(StringUtils.hasText(tableName) ? tableName : "Token " + group.getTokenNo());
    } else {
      bill.setTableLabel(tableName);
      tokens.allocateTokenForNewQuotation(shopId, "cafe").ifPresent(bill::setTokenNo);
    }
    checkout.applyCartTotals(bill, new ArrayList<>(), BillingMode.REGULAR);
    return bill;
  }

  /** The shop customer for this guest: matched by phone, else made now that the cashier took the order. */
  private String customerFor(String shopId, CafeTableGroup group) {
    try {
      if (!StringUtils.hasText(group.getCustomerPhone())) {
        return quotations.customerOf(shopId, new CreateQuotationRequest()).id();
      }
      return customers.findOrCreate(shopId, group.getCustomerName(), group.getCustomerPhone()).id();
    } catch (RuntimeException e) {
      // The order matters more than the customer record; the bill still carries the name.
      log.warn("Could not link a customer for QR group {} in shop {}", group.getId(), shopId, e);
      return null;
    }
  }

  Purchase openBill(String shopId, String purchaseId) {
    Purchase bill =
        purchases.findById(purchaseId)
            .filter(p -> shopId.equals(p.getShopId()))
            .orElseThrow(() -> new ResourceNotFoundException("Order", "id", purchaseId));
    if (bill.getStatus() != PurchaseStatus.CREATED && bill.getStatus() != PurchaseStatus.PENDING) {
      throw new ValidationException(
          "This table's bill is already settled. Close the session; the guest scans again to order.");
    }
    return bill;
  }
}
