package com.inventory.plan.service.referral;

import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.ReferralReward;
import com.inventory.plan.domain.model.ReferralRewardStatus;
import com.inventory.plan.domain.model.ShopCreditSource;
import com.inventory.plan.domain.repository.ReferralRewardRepository;
import com.inventory.plan.mapper.ReferralRewardMapper;
import com.inventory.plan.rest.dto.response.ReferralRewardsResponse;
import com.inventory.common.tx.MongoTx;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.domain.model.ReferralReferrerCounter;
import com.inventory.plan.service.wallet.WalletService;
import com.inventory.plan.utils.constants.PricingConstants;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Referral cashback (§11, §24). When the referee's first plan order is paid and fulfilled, the reward
 * is recorded and credited to the referrer's wallet in the same call: no hold and no scheduled job. A
 * later refund claws it back.
 */
@Slf4j
@Service
public class ReferralRewardService {

  /** Hard ceiling whatever the configuration says (§24). */
  static final BigDecimal MAX_REWARD_PERCENT = BigDecimal.TEN;
  static final String VOID_CAP_REACHED = "REFERRER_CAP_REACHED";
  private static final Set<ReferralRewardStatus> COUNTS_TOWARDS_CAP = EnumSet.of(ReferralRewardStatus.PENDING,
      ReferralRewardStatus.APPROVED, ReferralRewardStatus.CREDITING, ReferralRewardStatus.CREDITED,
      ReferralRewardStatus.CLAWED_BACK);
  /** Not yet credited: only rewards recorded before instant credit can still be in these. */
  private static final Set<ReferralRewardStatus> RELEASABLE =
      EnumSet.of(ReferralRewardStatus.PENDING, ReferralRewardStatus.APPROVED);
  private static final int LIST_LIMIT = 100;
  private static final int REVERSE_ATTEMPTS = 5;

  @Autowired
  private ReferralRewardRepository rewardRepository;

  @Autowired
  private ReferralAttributionService attributionService;

  @Autowired
  private WalletService walletService;

  @Autowired
  private MongoTemplate mongoTemplate;

  @Autowired
  private ShopPort shopProvider;

  @Autowired
  private MongoTx mongoTx;

  @Autowired
  private ReferralRewardMapper rewardMapper;

  @Value("${referral.reward.percent:10}")
  BigDecimal configuredPercent = BigDecimal.TEN;

  @Value("${referral.reward.max-per-referrer:20}")
  long maxPerReferrer = 20;

  @Value("${referral.reward.cap-period-days:365}")
  long capPeriodDays = 365;

  Clock clock = Clock.systemUTC();

  /**
   * The reward for a fulfilled order, if the referee has a resolved referrer and paid something for
   * the plan, credited to the referrer's wallet straight away. At most one per referee: a later order
   * never earns a second reward. Calling it again for the same order retries a credit that failed.
   */
  public Optional<ReferralReward> recordForOrder(PlanPaymentOrder order) {
    // Add-on-only orders have no plan line and never earn a reward (§11); rewardBase would be zero anyway.
    if (order.isAddOnOnly()) {
      return Optional.empty();
    }
    Optional<String> referrer = attributionService.resolvedReferrer(order.getShopId());
    if (referrer.isEmpty() || order.getItems() == null) {
      return Optional.empty();
    }
    BigDecimal base = rewardBase(order.getItems());
    if (base.signum() <= 0) {
      return Optional.empty();
    }
    Instant now = clock.instant();
    BigDecimal percent = effectivePercent();
    ReferralReward reward = ReferralReward.builder()
        .referrerShopId(referrer.get())
        .refereeShopId(order.getShopId())
        .orderId(order.getId())
        .planCode(order.getPlanCode())
        .basePlanAmount(base)
        .rewardPercent(percent)
        .rewardAmount(rewardAmount(base, percent))
        .status(ReferralRewardStatus.CREDITING)
        .createdAt(now)
        .updatedAt(now)
        .build();
    Optional<ReferralReward> recorded;
    try {
      recorded = Optional.of(mongoTx.run(MongoTx.REFERRAL_REWARD, referrer.get(), () -> {
        // written first, so two rewards for one referrer at once conflict instead of both passing the cap
        bumpReferrerCounter(referrer.get(), now);
        ReferralReward toSave = reward.toBuilder().build();
        if (capReached(referrer.get(), now)) {
          toSave.setStatus(ReferralRewardStatus.VOID);
          toSave.setVoidReason(VOID_CAP_REACHED);
          toSave.setVoidedAt(now);
        }
        return rewardRepository.insert(toSave);
      }));
    } catch (DuplicateKeyException e) {
      recorded = rewardRepository.findByOrderId(order.getId());
    }
    // after the transaction, so the wallet is credited only for a reward that is saved
    return recorded.map(saved -> saved.getStatus() == ReferralRewardStatus.CREDITING
        ? finishCredit(saved).orElse(saved)
        : saved);
  }

  /** The plan line as paid: after its voucher discount and after wallet credit (§24, decision 3). */
  static BigDecimal rewardBase(List<OrderLine> items) {
    return items.stream()
        .filter(line -> PricingConstants.ITEM_TYPE_PLAN.equals(line.getType()))
        .map(line -> nz(line.getLineTotal()).subtract(nz(line.getWalletCredit())))
        .reduce(BigDecimal.ZERO, BigDecimal::add)
        .max(BigDecimal.ZERO);
  }

  static BigDecimal rewardAmount(BigDecimal base, BigDecimal percent) {
    return base.multiply(percent).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
  }

  BigDecimal effectivePercent() {
    BigDecimal configured = configuredPercent == null ? BigDecimal.ZERO : configuredPercent;
    return configured.max(BigDecimal.ZERO).min(MAX_REWARD_PERCENT);
  }

  private void bumpReferrerCounter(String referrerShopId, Instant now) {
    mongoTemplate.upsert(new Query(Criteria.where("_id").is(referrerShopId)),
        new Update().inc("rewardsRecorded", 1).set("updatedAt", now), ReferralReferrerCounter.class);
  }

  private boolean capReached(String referrerShopId, Instant now) {
    long recent = rewardRepository.countByReferrerShopIdAndStatusInAndCreatedAtAfter(
        referrerShopId, COUNTS_TOWARDS_CAP, now.minus(Duration.ofDays(capPeriodDays)));
    return recent >= maxPerReferrer;
  }

  /**
   * Wallet credit (idempotent per reward), then CREDITING → CREDITED. Empty when the credit failed (the
   * reward stays CREDITING and the next call for it retries) or another caller finished it first.
   */
  Optional<ReferralReward> finishCredit(ReferralReward reward) {
    try {
      walletService.credit(reward.getReferrerShopId(), reward.getRewardAmount(), ShopCreditSource.REFERRAL_REWARD,
          reward.getId(), "Referral reward for order " + reward.getOrderId(), null);
    } catch (RuntimeException e) {
      log.error("Crediting referral reward {} failed; it stays CREDITING until retried: {}", reward.getId(),
          e.getMessage(), e);
      return Optional.empty();
    }
    Instant now = clock.instant();
    Query crediting = new Query(Criteria.where("_id").is(reward.getId()).and("status").is(ReferralRewardStatus.CREDITING));
    Update update = new Update().set("status", ReferralRewardStatus.CREDITED).set("creditedAt", now).set("updatedAt", now);
    return Optional.ofNullable(mongoTemplate.findAndModify(crediting, update,
        FindAndModifyOptions.options().returnNew(true), ReferralReward.class));
  }

  /**
   * Undoes the reward for a refunded order (§24): PENDING or APPROVED → VOID; CREDITED → CLAWED_BACK
   * with a wallet clawback. A reward being credited right now is finished first, then clawed back, so
   * a refund racing the credit always ends with the money taken back.
   */
  public Optional<ReferralReward> reverseForOrder(String orderId, String reason, String actorUserId) {
    for (int attempt = 0; attempt < REVERSE_ATTEMPTS; attempt++) {
      Optional<ReferralReward> found = rewardRepository.findByOrderId(orderId);
      if (found.isEmpty()) {
        return Optional.empty();
      }
      ReferralReward reward = found.get();
      switch (reward.getStatus()) {
        case VOID, CLAWED_BACK -> {
          return found;
        }
        case PENDING, APPROVED -> {
          Optional<ReferralReward> voided = voidReward(reward.getId(), RELEASABLE, reason);
          if (voided.isPresent()) {
            return voided;
          }
        }
        case CREDITING -> finishCredit(reward);
        case CREDITED -> {
          walletService.clawback(reward.getReferrerShopId(), reward.getRewardAmount(), reward.getId(),
              "Referral reward reversed: " + reason, actorUserId);
          Optional<ReferralReward> clawedBack = transition(reward.getId(), ReferralRewardStatus.CREDITED,
              new Update().set("status", ReferralRewardStatus.CLAWED_BACK).set("clawedBackAt", clock.instant())
                  .set("voidReason", reason));
          if (clawedBack.isPresent()) {
            return clawedBack;
          }
        }
      }
    }
    throw new IllegalStateException("Referral reward for order " + orderId + " kept changing; retry the refund");
  }

  /** PENDING or APPROVED (or the given statuses) → VOID. Empty if it was in none of them. */
  Optional<ReferralReward> voidReward(String rewardId, Set<ReferralRewardStatus> from, String reason) {
    Instant now = clock.instant();
    Query query = new Query(Criteria.where("_id").is(rewardId).and("status").in(from));
    Update update = new Update().set("status", ReferralRewardStatus.VOID).set("voidReason", reason)
        .set("voidedAt", now).set("updatedAt", now);
    return Optional.ofNullable(mongoTemplate.findAndModify(query, update,
        FindAndModifyOptions.options().returnNew(true), ReferralReward.class));
  }

  private Optional<ReferralReward> transition(String rewardId, ReferralRewardStatus from, Update update) {
    Query query = new Query(Criteria.where("_id").is(rewardId).and("status").is(from));
    update.set("updatedAt", clock.instant());
    return Optional.ofNullable(mongoTemplate.findAndModify(query, update,
        FindAndModifyOptions.options().returnNew(true), ReferralReward.class));
  }

  public ReferralRewardsResponse listForReferrer(String shopId) {
    List<ReferralReward> rewards =
        rewardRepository.findByReferrerShopIdOrderByCreatedAtDesc(shopId, PageRequest.of(0, LIST_LIMIT));
    Set<String> refereeIds = rewards.stream()
        .map(ReferralReward::getRefereeShopId)
        .filter(Objects::nonNull)
        .collect(Collectors.toSet());
    Map<String, String> refereeNames = new HashMap<>();
    refereeIds.forEach(id -> refereeNames.put(id, ""));
    shopProvider.referralShops(refereeIds)
        .forEach(shop -> refereeNames.put(shop.shopId(), shop.name() == null ? "" : shop.name()));
    return rewardMapper.toRewardsResponse(rewards, refereeNames);
  }

  private static BigDecimal nz(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }
}
