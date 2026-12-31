package com.inventory.plan.service;

import com.inventory.common.tx.MongoTx;
import com.inventory.plan.domain.model.AddOn;
import com.inventory.plan.domain.model.AddOnBillingType;
import com.inventory.plan.domain.model.AddOnGrantType;
import com.inventory.plan.domain.model.EndedStaff;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.domain.model.ShopAddOnSource;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.domain.repository.ShopAddOnRepository;
import com.inventory.plan.mapper.AddOnMapper;
import com.inventory.plan.rest.dto.response.ShopAddOnResponse;
import com.inventory.plan.utils.AddOnEligibility;
import com.inventory.plan.utils.constants.PricingConstants;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Add-ons a shop holds: granting them (once per order), reading the live ones for entitlements,
 * moving the end of extra staff with their plan, and spending purchased OCR credits.
 */
@Service
@Slf4j
public class ShopAddOnService {

  @Autowired
  private ShopAddOnRepository shopAddOnRepository;

  @Autowired
  private AddOnCatalogueService catalogue;

  @Autowired
  private MongoTemplate mongoTemplate;

  @Autowired
  private EntitlementService entitlementService;

  @Autowired
  private AddOnMapper addOnMapper;

  @Autowired
  private PlanTransactionRepository planTransactionRepository;

  @Autowired
  private StaffCoverage staffCoverage;

  Clock clock = Clock.systemUTC();

  /** Add-ons that have not expired, OCR credits included. */
  public List<ShopAddOn> live(String shopId, Instant now) {
    return shopAddOnRepository.findByShopId(shopId).stream()
        .filter(addOn -> addOn.isLive(now))
        .toList();
  }

  /** Every add-on the shop has held, newest first. */
  public List<ShopAddOnResponse> describe(String shopId) {
    Instant now = clock.instant();
    return shopAddOnRepository.findByShopId(shopId).stream()
        .sorted(Comparator.comparing(ShopAddOn::getPurchasedAt, Comparator.nullsLast(Comparator.reverseOrder())))
        .map(addOn -> addOnMapper.toShopAddOnResponse(addOn, now))
        .toList();
  }

  /**
   * Grants every add-on line of a paid order. Annual add-ons end with {@code termEndsAt}; OCR
   * credits never expire. Safe to repeat: the (order, add-on) unique index turns a second grant
   * into a no-op.
   */
  public void grantForOrder(PlanPaymentOrder order, Instant termEndsAt) {
    List<OrderLine> lines = grantedLines(order);
    if (lines.isEmpty()) {
      return;
    }
    List<String> unsnapshotted = lines.stream().filter(line -> line.getGrantType() == null)
        .map(OrderLine::getCode).toList();
    Map<String, AddOn> addOns = unsnapshotted.isEmpty() ? Map.of() : catalogue.byCode(unsnapshotted);
    Instant now = clock.instant();
    for (OrderLine line : lines) {
      AddOn addOn = line.getGrantType() != null ? asPriced(line) : addOns.get(line.getCode());
      if (addOn == null) {
        throw new IllegalStateException("Add-on " + line.getCode() + " on order " + order.getId() + " no longer exists");
      }
      ShopAddOn grant = newGrant(order.getShopId(), addOn, line.getQuantity(), now, termEndsAt);
      if (addOn.getGrantType() == AddOnGrantType.STAFF) {
        setStaffTerm(grant, order, line, termEndsAt, now);
      }
      grant.setSourceOrderId(order.getId());
      grant.setSource(ShopAddOnSource.ORDER);
      insertOnce(grant);
    }
    entitlementService.invalidate(order.getShopId());
  }

  /**
   * Staff bought with a plan start with its term, so a renewal's staff do not add to the running
   * ones. A top-up starts now; what was paid covers it to the end of the last paid term.
   */
  private void setStaffTerm(ShopAddOn grant, PlanPaymentOrder order, OrderLine line, Instant termEndsAt,
      Instant now) {
    grant.setAmountPaid(line.getLineTotal());
    if (order.isAddOnOnly()) {
      grant.setStartsAt(now);
      grant.setPaidUntil(staffCoverage.paidUntil(order.getShopId(), line.getPlanCode(), termEndsAt, now));
      return;
    }
    grant.setStartsAt(planTransactionRepository.findFirstByPaymentOrderId(order.getId())
        .map(PlanTransaction::getTermStartsAt)
        .orElseThrow(() -> new IllegalStateException("Order " + order.getId() + " has no plan grant yet")));
    grant.setPaidUntil(termEndsAt);
  }

  /** Whether an earlier attempt already granted the order's extra staff, ended or taken back since included. */
  public boolean staffGranted(String orderId) {
    return shopAddOnRepository.findBySourceOrderId(orderId).stream()
        .anyMatch(addOn -> addOn.getGrantType() == AddOnGrantType.STAFF);
  }

  /**
   * Whether any add-on the order grants ends with a term (annual, not OCR credits or one-time), so
   * granting it needs a term end still in the future.
   */
  /**
   * For an add-on-only order: the first non-stackable add-on on it that the shop already holds from
   * another order (bought twice in parallel, or granted by an admin since checkout), or empty.
   */
  public Optional<String> alreadyHeldOnce(PlanPaymentOrder order, Instant now) {
    List<OrderLine> lines = grantedLines(order).stream()
        .filter(line -> PricingConstants.ITEM_TYPE_ADDON.equals(line.getType()))
        .toList();
    if (lines.isEmpty()) {
      return Optional.empty();
    }
    Set<String> held = new HashSet<>();
    for (ShopAddOn addOn : live(order.getShopId(), now)) {
      if (!order.getId().equals(addOn.getSourceOrderId()) && addOn.getAddOnCode() != null) {
        held.add(addOn.getAddOnCode());
      }
    }
    Map<String, AddOn> addOns = catalogue.byCode(lines.stream().map(OrderLine::getCode).toList());
    return lines.stream().map(line -> addOns.get(line.getCode()))
        .filter(addOn -> addOn != null && AddOnEligibility.isHeldOnce(addOn, held))
        .map(AddOn::getCode)
        .findFirst();
  }

  public boolean needsTermEnd(PlanPaymentOrder order) {
    List<OrderLine> lines = grantedLines(order);
    if (lines.isEmpty()) {
      return false;
    }
    Map<String, AddOn> addOns = catalogue.byCode(lines.stream().map(OrderLine::getCode).toList());
    return lines.stream().map(line -> addOns.get(line.getCode()))
        // An add-on missing from the catalogue fails in grantForOrder; count it as needing a term.
        .anyMatch(addOn -> addOn == null || endsWithTerm(addOn));
  }

  private static List<OrderLine> grantedLines(PlanPaymentOrder order) {
    return order.getItems() == null ? List.of() : order.getItems().stream()
        .filter(line -> PricingConstants.ITEM_TYPE_ADDON.equals(line.getType())
            || PricingConstants.ITEM_TYPE_OCR_TOPUP.equals(line.getType()))
        .toList();
  }

  private static boolean endsWithTerm(AddOn addOn) {
    return addOn.getGrantType() != AddOnGrantType.OCR_CREDITS && addOn.getBillingType() != AddOnBillingType.ONE_TIME;
  }

  /**
   * Ends every add-on a refunded order granted, now. Unused purchased OCR credits are forfeited;
   * credits already spent are not recovered. Safe to repeat.
   */
  public void revokeForOrder(PlanPaymentOrder order) {
    Instant now = clock.instant();
    Criteria granted = Criteria.where("sourceOrderId").is(order.getId()).and("revokedAt").is(null);
    mongoTemplate.updateMulti(new Query(Criteria.where("sourceOrderId").is(order.getId()).and("revokedAt").is(null)
            .and("grantType").is(AddOnGrantType.OCR_CREDITS)),
        new Update().set("remainingCredits", 0), ShopAddOn.class);
    long revoked = mongoTemplate.updateMulti(new Query(granted),
        new Update().set("revokedAt", now).set("expiresAt", now), ShopAddOn.class).getModifiedCount();
    if (revoked > 0) {
      log.info("Revoked {} add-on(s) of refunded order {} for shop {}", revoked, order.getId(), order.getShopId());
    }
    entitlementService.invalidate(order.getShopId());
  }

  /** Platform-admin grant outside an order. {@code expiresAt} is ignored for OCR credits. */
  public ShopAddOn grantByAdmin(String shopId, AddOn addOn, int quantity, Instant expiresAt,
      String actorUserId, String note) {
    ShopAddOn grant = newGrant(shopId, addOn, quantity, clock.instant(), expiresAt);
    grant.setSource(ShopAddOnSource.ADMIN);
    grant.setGrantedByUserId(actorUserId);
    grant.setNote(note);
    if (addOn.getGrantType() == AddOnGrantType.STAFF) {
      grant.setAmountPaid(BigDecimal.ZERO);
    }
    ShopAddOn saved = mongoTemplate.insert(grant);
    entitlementService.invalidate(shopId);
    return saved;
  }

  /**
   * Moves the staff add-ons that end with the plan ({@code oldEnd}) to its new end. Those bought for
   * an earlier term stay, or they would add to the ones that replaced them. {@code paidUntil} stays:
   * nothing was paid for the added time.
   */
  public void extendStaff(String shopId, String planCode, Instant oldEnd, Instant newEnd) {
    List<ShopAddOn> endingLast = staffOn(shopId, planCode).stream()
        .filter(staff -> oldEnd.equals(staff.getExpiresAt()))
        .toList();
    endingLast.forEach(staff -> staff.setExpiresAt(newEnd));
    saveStaff(shopId, endingLast);
  }

  /**
   * For a plan the shop starts afresh: ends now the staff add-ons that an upgrade away from it already
   * credited, so they do not count, get credited or be owed again; their amount becomes zero. Staff no
   * upgrade credited (the shop left by a refund) are still paid for and stay.
   */
  public void endLeftoverStaff(String shopId, String planCode) {
    Instant now = clock.instant();
    Optional<Instant> creditedAt = staffCoverage.upgradeLastCreditedAt(shopId, planCode);
    List<ShopAddOn> leftover = staffOn(shopId, planCode).stream()
        .filter(staff -> creditedAt.isPresent() && staff.getPurchasedAt().isBefore(creditedAt.get()))
        .filter(staff -> staff.getExpiresAt() == null || staff.getExpiresAt().isAfter(now))
        .toList();
    leftover.forEach(staff -> {
      staff.setExpiresAt(now);
      staff.setAmountPaid(BigDecimal.ZERO);
    });
    saveStaff(shopId, leftover);
  }

  /**
   * Ends the plan's staff add-ons that would outlive it at {@code planEnd}, and lowers what each was
   * paid to the years it keeps. Safe to repeat: an add-on already ended there is not returned again.
   */
  public List<EndedStaff> endStaffWithPlan(String shopId, String planCode, Instant planEnd) {
    List<ShopAddOn> outliving = staffOn(shopId, planCode).stream()
        .filter(staff -> staff.getExpiresAt() != null && staff.getExpiresAt().isAfter(planEnd))
        .toList();
    if (outliving.isEmpty()) {
      return List.of();
    }
    List<PlanTransaction> paidTerms = staffCoverage.paidTerms(shopId, planCode);
    Instant now = clock.instant();
    List<EndedStaff> ended = outliving.stream().map(staff -> endStaff(staff, paidTerms, planEnd, now)).toList();
    saveStaff(shopId, outliving);
    return ended;
  }

  /**
   * The amount is split evenly over the paid terms the staff covered, never by days. The year under
   * way is kept whole while the plan still runs, granted months included.
   */
  private static EndedStaff endStaff(ShopAddOn staff, List<PlanTransaction> paidTerms, Instant planEnd, Instant now) {
    staff.setExpiresAt(planEnd);
    BigDecimal paid = staff.getAmountPaid();
    if (paid == null || paid.signum() <= 0 || !staff.getPaidUntil().isAfter(planEnd)) {
      return new EndedStaff(staff.getId(), staff.getSourceOrderId(), BigDecimal.ZERO);
    }
    List<Instant> years = paidTerms.stream()
        // a term refunded before the staff were bought was never part of their price
        .filter(term -> term.getRefundedAt() == null || !term.getRefundedAt().isBefore(staff.getPurchasedAt()))
        .map(PlanTransaction::getTermEndsAt)
        .filter(end -> end.isAfter(staff.getStartsAt()) && !end.isAfter(staff.getPaidUntil()))
        .toList();
    List<Instant> keptYears = years.stream().filter(end -> !end.isAfter(planEnd)).toList();
    boolean stillRuns = planEnd.isAfter(now) && planEnd.isAfter(staff.getStartsAt());
    int kept = Math.max(keptYears.size(), stillRuns ? 1 : 0);
    BigDecimal keptAmount = paid.multiply(BigDecimal.valueOf(kept))
        .divide(BigDecimal.valueOf(Math.max(1, years.size())), 2, RoundingMode.HALF_UP);
    staff.setAmountPaid(keptAmount);
    staff.setPaidUntil(keptYears.stream().max(Comparator.naturalOrder()).orElse(planEnd));
    return new EndedStaff(staff.getId(), staff.getSourceOrderId(), paid.subtract(keptAmount));
  }

  private List<ShopAddOn> staffOn(String shopId, String planCode) {
    return shopAddOnRepository.findByShopId(shopId).stream()
        .filter(addOn -> addOn.getGrantType() == AddOnGrantType.STAFF && addOn.getRevokedAt() == null
            && planCode.equals(addOn.getPlanCode()))
        .toList();
  }

  private void saveStaff(String shopId, List<ShopAddOn> staff) {
    if (staff.isEmpty()) {
      return;
    }
    shopAddOnRepository.saveAll(staff);
    MongoTx.afterCommit(() -> entitlementService.invalidate(shopId));
  }

  /** Purchased OCR credits left across all top-ups. */
  public int ocrCreditsRemaining(String shopId) {
    Aggregation aggregation = Aggregation.newAggregation(
        Aggregation.match(ocrCreditsWithBalance(shopId, 1)),
        Aggregation.group().sum("remainingCredits").as("total"));
    Document result = mongoTemplate.aggregate(aggregation, ShopAddOn.class, Document.class).getUniqueMappedResult();
    return result == null ? 0 : ((Number) result.get("total")).intValue();
  }

  /**
   * Spends one purchased OCR credit, oldest top-up first. Conditional, so parallel scans cannot
   * take a balance below zero (r4.14). Returns false when no credit is left.
   */
  public boolean consumeOcrCredit(String shopId) {
    Query query = new Query(ocrCreditsWithBalance(shopId, 1)).with(Sort.by(Sort.Direction.ASC, "purchasedAt"));
    ShopAddOn spent = mongoTemplate.findAndModify(query, new Update().inc("remainingCredits", -1),
        FindAndModifyOptions.options().returnNew(true), ShopAddOn.class);
    return spent != null;
  }

  private void insertOnce(ShopAddOn grant) {
    try {
      mongoTemplate.insert(grant);
      log.info("Granted add-on {} x{} to shop {} for order {}",
          grant.getAddOnCode(), grant.getQuantity(), grant.getShopId(), grant.getSourceOrderId());
    } catch (DuplicateKeyException e) {
      log.info("Add-on {} for order {} already granted", grant.getAddOnCode(), grant.getSourceOrderId());
    }
  }

  /** The add-on as it was when the order was priced (orders priced before the copy existed read the catalogue). */
  static AddOn asPriced(OrderLine line) {
    return AddOn.builder()
        .code(line.getCode())
        .name(line.getName())
        .grantType(line.getGrantType())
        .grantsFeature(line.getGrantsFeature())
        .grantsQuantity(line.getGrantsQuantity())
        .billingType(line.getBillingType())
        .planCode(line.getPlanCode())
        .build();
  }

  private static ShopAddOn newGrant(String shopId, AddOn addOn, int quantity, Instant now, Instant termEndsAt) {
    int perUnit = addOn.getGrantsQuantity() != null ? addOn.getGrantsQuantity() : 1;
    int granted = perUnit * quantity;
    boolean credits = addOn.getGrantType() == AddOnGrantType.OCR_CREDITS;
    return ShopAddOn.builder()
        .shopId(shopId)
        .addOnCode(addOn.getCode())
        .name(addOn.getName())
        .grantType(addOn.getGrantType())
        .grantsFeature(addOn.getGrantsFeature())
        .quantity(quantity)
        .grantedQuantity(granted)
        .remainingCredits(credits ? granted : null)
        .purchasedAt(now)
        .expiresAt(endsWithTerm(addOn) ? termEndsAt : null)
        .createdAt(now)
        .planCode(addOn.getGrantType() == AddOnGrantType.STAFF ? addOn.getPlanCode() : null)
        .build();
  }

  private static Criteria ocrCreditsWithBalance(String shopId, int atLeast) {
    return Criteria.where("shopId").is(shopId)
        .and("grantType").is(AddOnGrantType.OCR_CREDITS)
        .and("remainingCredits").gte(atLeast);
  }
}
