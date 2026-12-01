package com.inventory.plan.service;

import com.inventory.plan.api.UsageGate;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.Usage;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.UsageRepository;
import com.inventory.plan.mapper.PlanMapper;
import com.inventory.plan.mapper.UsageMapper;
import com.inventory.plan.rest.dto.request.RecordUsageRequest;
import com.inventory.plan.rest.dto.response.UsageResponse;
import com.inventory.plan.api.port.ShopPort.ShopInfo;
import com.inventory.plan.utils.PlanUtils;
import com.inventory.plan.utils.constants.PlanConstants;
import com.inventory.plan.validation.PlanValidator;
import com.inventory.user.service.UserShopMembershipService;
import java.time.temporal.ChronoUnit;
import lombok.extern.slf4j.Slf4j;
import org.bson.types.Decimal128;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Service
@Slf4j
public class UsageService implements UsageGate {

  @Autowired
  private UsageRepository usageRepository;

  @Autowired
  private PlanRepository planRepository;

  @Autowired
  private ShopPort shopProvider;

  @Autowired
  private PlanMapper planMapper;

  @Autowired(required = false)
  private UserShopMembershipService userShopMembershipService;

  @Autowired
  private PlanValidator planValidator;

  @Autowired
  private UsageMapper usageMapper;

  @Autowired
  private EffectivePlanResolver effectivePlanResolver;

  @Autowired
  private MongoTemplate mongoTemplate;

  public String getCurrentMonthKey() {
    return PlanUtils.getCurrentMonthKey();
  }

  @Transactional(readOnly = true)
  public Usage getOrCreateCurrentMonthUsage(String shopId) {
    String month = getCurrentMonthKey();
    return usageRepository.findByShopIdAndMonth(shopId, month)
        .orElseGet(() -> createUsage(shopId, month));
  }

  /**
   * This month's record, created with zero counts if missing. One upsert on (shopId, month), so two
   * requests at the start of a month find the same record instead of each saving one (the unique
   * {@code shop_month_idx}, created on the database by script, backs this up).
   */
  public Usage createUsage(String shopId, String month) {
    return upsertMonth(shopId, month, new Update());
  }

  @Transactional(readOnly = true)
  public UsageResponse getCurrentUsage(String shopId) {
    Usage usage = getOrCreateCurrentMonthUsage(shopId);
    return planMapper.toUsageResponse(usage);
  }

  @Override
  @Transactional(readOnly = true)
  public void checkCanAddBill(String shopId, BigDecimal amount, int countDelta) {
    ShopInfo shopInfo = getShopInfo(shopId);
    Plan plan = resolveEffectivePlan(shopInfo);
    Usage usage = getOrCreateCurrentMonthUsage(shopId);

    if (plan.isUnlimited()) {
      return;
    }

    if (plan.getBillingLimit() != null) {
      BigDecimal newTotal = (usage.getBillingAmountUsed() != null ? usage.getBillingAmountUsed() : BigDecimal.ZERO)
          .add(amount != null ? amount : BigDecimal.ZERO);
      if (newTotal.compareTo(plan.getBillingLimit()) > 0) {
        throw new com.inventory.common.exception.ValidationException(
            "Billing limit reached. Maximum monthly billing amount: " + plan.getBillingLimit());
      }
    }

    if (plan.getBillCountLimit() != null) {
      int newCount = (usage.getBillCountUsed() != null ? usage.getBillCountUsed() : 0) + countDelta;
      if (newCount > plan.getBillCountLimit()) {
        throw new com.inventory.common.exception.ValidationException(
            "Bill count limit reached. Maximum bills per month: " + plan.getBillCountLimit());
      }
    }
  }

  @Transactional
  public UsageResponse recordUsage(String shopId, RecordUsageRequest request) {
    planValidator.validateRecordUsageRequest(request);

    ShopInfo shopInfo = getShopInfo(shopId);
    Plan plan = resolveEffectivePlan(shopInfo);
    Usage usage = getOrCreateCurrentMonthUsage(shopId);

    planValidator.validateUsageWithinLimits(plan, usage, request);

    return planMapper.toUsageResponse(increment(shopId, request));
  }

  /**
   * Counts one completed bill against this month's usage, atomically.
   *
   * <p>For checkout, which has already run {@link #checkCanAddBill} for this bill: no second read
   * and no second limit check (the bill is already saved when this runs, so failing here could
   * only leave a completed bill uncounted). Two bills completed at the same moment are both
   * counted; read-modify-save used to lose one.
   */
  @Override
  public void recordCompletedBill(String shopId, BigDecimal amount) {
    RecordUsageRequest request = new RecordUsageRequest();
    request.setBillingAmount(amount != null ? amount : BigDecimal.ZERO);
    request.setBillCount(1);
    increment(shopId, request);
  }

  /** $inc the request's positive deltas on this month's record (created if missing); returns it. */
  private Usage increment(String shopId, RecordUsageRequest request) {
    Update update = new Update();
    boolean amount = request.getBillingAmount() != null && request.getBillingAmount().signum() > 0;
    update.inc("billingAmountUsed", amount ? new Decimal128(request.getBillingAmount()) : new Decimal128(BigDecimal.ZERO));
    incIfPositive(update, "billCountUsed", request.getBillCount());
    incIfPositive(update, "smsUsed", request.getSmsCount());
    incIfPositive(update, "whatsappUsed", request.getWhatsappCount());
    return upsertMonth(shopId, getCurrentMonthKey(), update);
  }

  /**
   * Applies {@code deltas} to the shop's record for {@code month} in one findAndModify upsert
   * (created if missing, counts not in {@code deltas} start at 0); returns the record after.
   */
  private Usage upsertMonth(String shopId, String month, Update deltas) {
    // millisecond precision, as stored, so "created by this call" can be told from the result
    Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    Update update = deltas.set("updatedAt", now)
        .setOnInsert("shopId", shopId)
        .setOnInsert("month", month)
        .setOnInsert("createdAt", now);
    for (String counter : List.of("billCountUsed", "smsUsed", "whatsappUsed", "ocrUsed")) {
      if (!deltas.modifies(counter)) {
        update.setOnInsert(counter, 0);
      }
    }
    if (!deltas.modifies("billingAmountUsed")) {
      update.setOnInsert("billingAmountUsed", new Decimal128(BigDecimal.ZERO));
    }
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("month").is(month));
    Usage after = mongoTemplate.findAndModify(
        query, update, FindAndModifyOptions.options().upsert(true).returnNew(true), Usage.class);
    if (after != null && now.equals(after.getCreatedAt())) {
      purgeOldUsage(shopId); // this call created the month
    }
    return after;
  }

  private static void incIfPositive(Update update, String field, Integer delta) {
    update.inc(field, delta != null && delta > 0 ? delta : 0);
  }

  /**
   * Counts one scanned invoice against this month's included OCR quota. Atomic, so concurrent
   * scans are all counted.
   */
  public void recordOcrUsage(String shopId) {
    upsertMonth(shopId, getCurrentMonthKey(), new Update().inc("ocrUsed", 1));
  }

  /**
   * Counts one scan against the included quota only if the quota has room, in one conditional
   * write. Returns false when this month's included scans are used up.
   */
  public boolean recordIncludedOcrUnit(String shopId, int monthlyLimit) {
    if (monthlyLimit <= 0) {
      return false;
    }
    String month = getCurrentMonthKey();
    getOrCreateCurrentMonthUsage(shopId); // the month's record exists (one upsert when missing)
    // the limit is part of the filter: two scans at once cannot both take the last included one
    Query query = new Query(Criteria.where("shopId").is(shopId).and("month").is(month).orOperator(
        Criteria.where("ocrUsed").lt(monthlyLimit),
        Criteria.where("ocrUsed").is(null)));
    return mongoTemplate.updateFirst(query,
        new Update().inc("ocrUsed", 1).set("updatedAt", Instant.now()),
        Usage.class).getModifiedCount() == 1;
  }

  private void purgeOldUsage(String shopId) {
    List<Usage> usages = usageRepository.findByShopIdOrderByMonthDesc(shopId, PageRequest.of(0, 100));
    if (usages.size() > PlanConstants.MAX_USAGE_MONTHS_RETAINED) {
      for (int i = PlanConstants.MAX_USAGE_MONTHS_RETAINED; i < usages.size(); i++) {
        usageRepository.delete(usages.get(i));
      }
    }
  }

  /** Staff seats in use: active memberships whose role is not WORKER (workers are not seats). */
  public int getUserCountForShop(String shopId) {
    if (userShopMembershipService == null) {
      return 0;
    }
    return userShopMembershipService.staffCountForShop(shopId);
  }

  private ShopInfo getShopInfo(String shopId) {
    if (shopProvider == null) {
      throw new ResourceNotFoundException("Shop", "id", shopId);
    }
    return shopProvider.getShop(shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Shop", "id", shopId));
  }

  private Plan resolveEffectivePlan(ShopInfo shopInfo) {
    return effectivePlanResolver.resolve(shopInfo.planId());
  }
}
