package com.inventory.plan.service;

import com.inventory.plan.api.port.ShopPort;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.tx.MongoTx;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.Usage;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.domain.repository.UsageRepository;
import com.inventory.plan.mapper.PlanMapper;
import com.inventory.plan.mapper.PlanTransactionMapper;
import com.inventory.plan.rest.dto.response.PlanResponse;
import com.inventory.plan.rest.dto.response.ShopPlanStatusResponse;
import com.inventory.plan.rest.dto.response.UsageResponse;
import com.inventory.plan.api.port.ShopPort.ShopInfo;
import com.inventory.plan.service.order.OrderNotFulfillableException;
import com.inventory.plan.utils.PlanOptions;
import com.inventory.plan.utils.PlanScope;
import com.inventory.plan.utils.PlanUtils;
import com.inventory.plan.utils.PlanUtils;
import com.inventory.plan.validation.PlanAdminValidator;
import com.inventory.plan.validation.PlanValidator;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.plan.utils.constants.PlanMetricsConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;

@Service
@Slf4j
public class PlanService {

  @Autowired
  private PlanRepository planRepository;

  @Autowired
  private ShopPort shopProvider;

  @Autowired
  private UsageRepository usageRepository;

  @Autowired
  private PlanTransactionRepository planTransactionRepository;

  @Autowired
  private PlanMapper planMapper;

  @Autowired
  private PlanTransactionMapper planTransactionMapper;

  @Autowired
  private PlanValidator planValidator;

  @Autowired
  private PlanAdminValidator planAdminValidator;

  @Autowired
  private UsageService usageService;

  @Autowired
  private EffectivePlanResolver effectivePlanResolver;

  @Autowired
  private MetricsWrapper metrics;

  @Autowired
  private ShopSubscriptionService shopSubscriptionService;

  @Autowired
  private MongoTx mongoTx;
  /** Free-trial length for new shops; the same setting ShopService uses at registration. */
  @Value("${plan.trial-days:3}")
  int trialDays = 3;

  @Autowired
  private EntitlementService entitlementService;

  @Autowired
  private ShopAddOnService shopAddOnService;

  /**
   * List all plans (public - can be called before login for pricing page).
   */
  @Transactional(readOnly = true)
  public List<PlanResponse> listPlans() {
    return listPlansFor(null);
  }

  /** The plans a signed-in shop may buy: those of its business type. */
  @Transactional(readOnly = true)
  public List<PlanResponse> listPlansForShop(String shopId) {
    return listPlansFor(getShopInfo(shopId).verticalId());
  }

  private List<PlanResponse> listPlansFor(String shopVerticalId) {
    return effectivePlanResolver.catalogueFor(shopVerticalId).stream()
        .map(planMapper::toResponse)
        .map(this::withTrialDays)
        .collect(Collectors.toList());
  }

  @Transactional(readOnly = true)
  public PlanResponse getPlan(String planId) {
    Plan plan = planRepository.findById(planId)
        .orElseThrow(() -> new ResourceNotFoundException("Plan", "id", planId));
    return withTrialDays(planMapper.toResponse(plan));
  }

  /**
   * Refuses a lower plan while the shop's paid plan still has days left (A2, owner decision
   * 2026-11-21). Renewing the same plan and upgrading to a higher one are allowed (upgrade: owner
   * decision 2026-11-29; checkout credits the unused days, {@link UpgradeCreditService}); a shop on
   * its trial or with an ended plan may buy any plan. Quote and checkout both call this. A plan of
   * another business type passes here: pricing, which both run next, refuses it as not found.
   *
   * @throws BaseException {@code PLAN_CHANGE_NOT_ALLOWED} (409)
   */
  public void requirePlanChangeAllowed(String shopId, Plan plan) {
    ShopInfo shop = getShopInfo(shopId);
    if (PlanScope.matches(plan.getVerticalId(), shop.verticalId()) && hasPaidDaysLeft(shop, Instant.now())
        && !isSamePlan(shop.planId(), plan) && !isUpgrade(shop, plan)) {
      throw new BaseException(ErrorCode.PLAN_CHANGE_NOT_ALLOWED, ErrorCode.PLAN_CHANGE_NOT_ALLOWED.getMessage());
    }
  }

  private boolean isUpgrade(ShopInfo shop, Plan plan) {
    return planRepository.findById(shop.planId())
        .map(current -> PlanOptions.isUpgrade(effectivePlanResolver.catalogueFor(shop.verticalId()), current, plan))
        .orElse(false);
  }

  /**
   * When a newly paid term starts: at the current expiry for a renewal of the same plan with days
   * left (so no paid day is lost), else now.
   */
  Instant termStart(ShopInfo shop, Plan plan, Instant now) {
    return isEarlyRenewal(shop, plan, now) ? shop.planExpiryDate() : now;
  }

  /** Whether buying {@code plan} now renews the shop's running plan before it ends. */
  public boolean isEarlyRenewal(String shopId, Plan plan) {
    return isEarlyRenewal(getShopInfo(shopId), plan, Instant.now());
  }

  private boolean isEarlyRenewal(ShopInfo shop, Plan plan, Instant now) {
    return hasPaidDaysLeft(shop, now) && isSamePlan(shop.planId(), plan);
  }

  private static boolean hasPaidDaysLeft(ShopInfo shop, Instant now) {
    return shop.planId() != null && !shop.planId().isBlank()
        && shop.planExpiryDate() != null && shop.planExpiryDate().isAfter(now);
  }

  /** Same plan by id, or by code for a legacy duplicate of the same catalogue plan. */
  private boolean isSamePlan(String currentPlanId, Plan plan) {
    if (currentPlanId == null) {
      return false;
    }
    if (currentPlanId.equals(plan.getId())) {
      return true;
    }
    return planRepository.findById(currentPlanId)
        .map(current -> PlanOptions.isSamePlan(current, plan))
        .orElse(false);
  }

  /**
   * Grants the plan an order paid for, in one MongoDB transaction: the plan transaction (unique per
   * order, index {@code paymentOrderId_unique}), the shop's plan fields and its subscription. A
   * retried or parallel fulfilment finds the transaction and grants nothing; if two attempts race,
   * the unique index rejects the second. A renewal of the same plan extends from the current
   * expiry instead of from now. An HR plan started afresh ends extra staff left from an earlier stay
   * on it, before the order's own staff are granted.
   */
  public void grantForOrder(PlanPaymentOrder order) {
    try {
      mongoTx.run(MongoTx.PLAN_GRANT, order.getShopId(), () -> grantOnce(order));
    } catch (DuplicateKeyException e) {
      log.info("Plan for order {} was granted by a parallel attempt", order.getId());
    }
  }

  private void grantOnce(PlanPaymentOrder order) {
    if (planTransactionRepository.existsByPaymentOrderId(order.getId())) {
      log.info("Plan for order {} already granted", order.getId());
      return;
    }
    ShopInfo shop = shopProvider.getShop(order.getShopId())
        .orElseThrow(() -> new ResourceNotFoundException("Shop", "id", order.getShopId()));
    Plan plan = planRepository.findById(order.getPlanId())
        .orElseThrow(() -> new ResourceNotFoundException("Plan", "id", order.getPlanId()));
    if (!PlanScope.matches(plan.getVerticalId(), shop.verticalId())) {
      throw new OrderNotFulfillableException("Order " + order.getId() + " buys " + plan.getPlanName()
          + ", which is not sold to the shop's business type. Refund it.");
    }

    Instant now = Instant.now();
    Instant termStartsAt = termStart(shop, plan, now);
    if (hasPaidDaysLeft(shop, now) && !isSamePlan(shop.planId(), plan)) {
      // an upgrade (its unused days were credited at checkout), or a change made between checkout and payment
      log.info("Order {} replaces plan {} of shop {} that still had days left until {}",
          order.getId(), shop.planId(), order.getShopId(), shop.planExpiryDate());
    }
    int durationMonths = order.getDurationMonths() != null ? order.getDurationMonths() : 1;
    Instant termEndsAt = PlanUtils.plusMonths(termStartsAt, durationMonths);

    // the claim first: a second attempt fails on the unique index before touching the shop
    PlanTransaction tx = planTransactionMapper.toTransaction(order, plan, termStartsAt, termEndsAt, now);
    planTransactionRepository.insert(tx);
    shopProvider.updatePlan(order.getShopId(), plan.getId(), termEndsAt);
    shopSubscriptionService.recordGrant(new ShopInfo(order.getShopId(), plan.getId(), termEndsAt), order.getId());
    if (PlanScope.isHr(plan.getVerticalId()) && !termStartsAt.equals(shop.planExpiryDate())) {
      shopAddOnService.endLeftoverStaff(order.getShopId(), plan.getCode());
    }

    log.info("Granted plan {} to shop {} from {} until {} for order {}",
        plan.getPlanName(), order.getShopId(), termStartsAt, termEndsAt, order.getId());
    MongoTx.afterCommit(() -> metrics.record(
        PlanMetricsConstants.ASSIGNED_TOTAL,
        1,
        "module",
        PlanMetricsConstants.MODULE));
  }

  /**
   * Takes back the term a refunded order granted. If the shop still holds that term, it falls back to
   * the latest earlier term that has not ended or been refunded, else its plan expires now. A later
   * purchase that replaced the term is left alone. Safe to repeat.
   */
  public void revokeForOrder(PlanPaymentOrder order) {
    Optional<PlanTransaction> granted = planTransactionRepository.findFirstByPaymentOrderId(order.getId());
    if (granted.isEmpty() || granted.get().getRefundedAt() != null) {
      return;
    }
    PlanTransaction tx = granted.get();
    Instant now = Instant.now();
    ShopInfo shop = getShopInfo(order.getShopId());
    if (Objects.equals(shop.planId(), tx.getPlanId()) && Objects.equals(shop.planExpiryDate(), tx.getTermEndsAt())) {
      Optional<PlanTransaction> previous = planTransactionRepository
          .findByShopId(order.getShopId(), Sort.by(Sort.Direction.DESC, "createdAt")).stream()
          .filter(t -> !t.getId().equals(tx.getId()))
          .filter(t -> t.getRefundedAt() == null)
          .filter(t -> t.getCreatedAt() != null && tx.getCreatedAt() != null && t.getCreatedAt().isBefore(tx.getCreatedAt()))
          .filter(t -> t.getTermEndsAt() != null && t.getTermEndsAt().isAfter(now))
          .findFirst();
      String planId = previous.map(PlanTransaction::getPlanId).orElse(tx.getPlanId());
      Instant expiry = previous.map(PlanTransaction::getTermEndsAt).orElse(now);
      shopProvider.updatePlan(order.getShopId(), planId, expiry);
      syncSubscription(new ShopInfo(order.getShopId(), planId, expiry),
          previous.map(PlanTransaction::getPaymentOrderId).orElse(null));
      log.info("Revoked plan term of order {} for shop {}; plan {} until {}", order.getId(), order.getShopId(),
          planId, expiry);
    } else {
      log.info("Order {} term was already replaced for shop {}; plan left as is", order.getId(), order.getShopId());
    }
    tx.setRefundedAt(now);
    planTransactionRepository.save(tx);
    entitlementService.invalidate(order.getShopId());
  }

  /**
   * An admin plan grant without payment. The same plan extends from the later of now and the
   * current expiry, so remaining days are kept; another plan starts now and is allowed only when the
   * shop has no paid days left ({@link PlanAdminValidator#validateGrantTarget}). Records a
   * {@code ADMIN_GRANT} transaction with no order. Extra staff that end with the extended HR plan
   * move to its new end; a fresh HR term ends those left from an earlier stay on the plan.
   *
   * @return the shop's plan and expiry before and after the grant
   */
  public GrantResult grantByAdmin(String shopId, Plan plan, int durationMonths) {
    AtomicReference<GrantResult> granted = new AtomicReference<>();
    // the shop is read in its turn: a renewal just before would otherwise be overwritten
    mongoTx.run(MongoTx.PLAN_GRANT, shopId, () -> granted.set(grantByAdminOnce(shopId, plan, durationMonths)));
    GrantResult result = granted.get();
    entitlementService.invalidate(shopId);
    log.info("Admin granted plan {} to shop {} until {}", plan.getPlanName(), shopId, result.expiresAtAfter());
    metrics.record(PlanMetricsConstants.ASSIGNED_TOTAL, 1, "module", PlanMetricsConstants.MODULE);
    return result;
  }

  private GrantResult grantByAdminOnce(String shopId, Plan plan, int durationMonths) {
    ShopInfo shop = getShopInfo(shopId);
    planAdminValidator.validateGrantScope(plan.getPlanName(), plan.getVerticalId(), shop.verticalId());
    Instant now = Instant.now();
    boolean trial = shop.planId() == null || shop.planId().isBlank();
    planAdminValidator.validateGrantTarget(shop.planId(), shop.planExpiryDate(), plan.getId(), trial, now);
    // same rule as a paid renewal: a term of the same plan starts when the current one ends
    Instant termStartsAt = termStart(shop, plan, now);
    Instant termEndsAt = PlanUtils.plusMonths(termStartsAt, durationMonths);
    shopProvider.updatePlan(shopId, plan.getId(), termEndsAt);
    shopSubscriptionService.recordGrant(new ShopInfo(shopId, plan.getId(), termEndsAt), null);
    planTransactionRepository.save(
        planTransactionMapper.toAdminGrantTransaction(shopId, plan, durationMonths, termStartsAt, termEndsAt, now));
    if (PlanScope.isHr(plan.getVerticalId())) {
      if (termStartsAt.equals(shop.planExpiryDate())) {
        shopAddOnService.extendStaff(shopId, plan.getCode(), termStartsAt, termEndsAt);
      } else {
        shopAddOnService.endLeftoverStaff(shopId, plan.getCode());
      }
    }
    return new GrantResult(shop.planId(), shop.planExpiryDate(), plan.getId(), termEndsAt);
  }

  /** Plan and expiry of a shop before and after an admin grant. */
  public record GrantResult(String planIdBefore, Instant expiresAtBefore, String planIdAfter, Instant expiresAtAfter) {}

  /**
   * Get shop's plan status: plan, trial/expired, usage, suggested upsell plan.
   */
  @Transactional(readOnly = true)
  public ShopPlanStatusResponse getShopPlanStatus(String shopId) {
    ShopInfo shopInfo = getShopInfo(shopId);

    Plan plan = null;
    if (shopInfo.planId() != null && !shopInfo.planId().isBlank()) {
      plan = planRepository.findById(shopInfo.planId()).orElse(null);
    }
    boolean trial = (plan == null && shopInfo.planExpiryDate() != null);
    boolean planExpired = PlanUtils.isExpired(shopInfo.planExpiryDate());
    boolean trialExpired = trial && planExpired;

    Plan effectivePlan = plan != null ? plan : effectivePlanResolver.trialPlan();
    Usage usage = usageService.getOrCreateCurrentMonthUsage(shopId);
    UsageResponse usageResponse = planMapper.toUsageResponse(usage);

    PlanResponse suggestedPlan = getSuggestedPlan(shopInfo);

    int userCount = usageService.getUserCountForShop(shopId);
    int userLimit = effectivePlan.getUserLimit() != null ? effectivePlan.getUserLimit() : Integer.MAX_VALUE;
    boolean userLimitReached = userCount >= userLimit;

    var limits = planValidator.computeLimitsReached(effectivePlan, usage);

    ShopPlanStatusResponse status = planMapper.toShopPlanStatusResponse(
        shopId,
        shopInfo.planId(),
        plan != null ? planMapper.toResponse(plan) : null,
        shopInfo.planExpiryDate(),
        trial,
        trialExpired,
        planExpired,
        usageResponse,
        suggestedPlan,
        limits,
        userLimitReached);
    status.setTrialDays(trialDays);
    status.setCanBuyAddOnsAlone(entitlementService.paidTerm(shopId).isPresent());
    status.setTrialAvailable(!StringUtils.hasText(shopInfo.planId()) && shopInfo.planExpiryDate() == null);
    status.setPlanOptions(PlanOptions.of(effectivePlanResolver.catalogueFor(shopInfo.verticalId()), plan,
        shopInfo.planExpiryDate(), Instant.now()));
    status.setVerticalId(shopInfo.verticalId());
    return status;
  }

  private PlanResponse withTrialDays(PlanResponse response) {
    response.setTrialDays(trialDays);
    return response;
  }

  /**
   * Entitlements are read from the subscription, so a change whose sync failed is not finished: the
   * error propagates and the payment fulfilment step runs again. Reads never write it.
   */
  private void syncSubscription(ShopInfo shopInfo, String planPaymentId) {
    shopSubscriptionService.sync(shopInfo, planPaymentId);
  }

  private ShopInfo getShopInfo(String shopId) {
    if (shopProvider == null) {
      throw new ResourceNotFoundException("Shop", "id", shopId);
    }
    return shopProvider.getShop(shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Shop", "id", shopId));
  }

  /**
   * Get suggested next plan (via linkedId) for upsell.
   */
  @Transactional(readOnly = true)
  public PlanResponse getSuggestedPlan(String shopId) {
    ShopInfo shopInfo = getShopInfo(shopId);
    return getSuggestedPlan(shopInfo);
  }

  private PlanResponse getSuggestedPlan(ShopInfo shopInfo) {
    Plan current = null;
    if (shopInfo.planId() != null && !shopInfo.planId().isBlank()) {
      current = planRepository.findById(shopInfo.planId()).orElse(null);
    }
    if (current == null) {
      current = effectivePlanResolver.findTrialPlan().orElse(null);
    }
    if (current != null && current.getLinkedId() != null) {
      Optional<Plan> next = planRepository.findById(current.getLinkedId());
      return next.filter(plan -> PlanScope.matches(plan.getVerticalId(), shopInfo.verticalId()))
          .map(planMapper::toResponse)
          .orElse(null);
    }
    return null;
  }
}
