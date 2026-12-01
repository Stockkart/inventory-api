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
 * Referral cashback (§11, §24). A reward is recorded when the referee's first plan order is fulfilled,
 * held for the hold period, then credited to the referrer's wallet by the hold-release job.
 */
@Slf4j
@Service
public class ReferralRewardService {

  /** Hard ceiling whatever the configuration says (§24). */
  static final BigDecimal MAX_REWARD_PERCENT = BigDecimal.TEN;
  static final String VOID_CAP_REACHED = "REFERRER_CAP_REACHED";
  /** A CREDITING claim older than this is taken to be from a crashed run and resumed. */
  static final Duration CREDITING_LEASE = Duration.ofMinutes(5);
  private static final Set<ReferralRewardStatus> COUNTS_TOWARDS_CAP = EnumSet.of(ReferralRewardStatus.PENDING,
      ReferralRewardStatus.APPROVED, ReferralRewardStatus.CREDITING, ReferralRewardStatus.CREDITED,
      ReferralRewardStatus.CLAWED_BACK);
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

  @Value("${referral.reward.hold-days:15}")
  long holdDays = 15;

  @Value("${referral.reward.max-per-referrer:20}")
  long maxPerReferrer = 20;

  @Value("${referral.reward.cap-period-days:365}")
  long capPeriodDays = 365;

  Clock clock = Clock.systemUTC();

  /**
   * The reward for a fulfilled order, if the referee has a resolved referrer and paid something for
   * the plan. At most one per referee: a later order never earns a second reward.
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
        .status(ReferralRewardStatus.PENDING)
        .holdUntil(now.plus(Duration.ofDays(holdDays)))
        .createdAt(now)
        .updatedAt(now)
        .build();
    try {
      return Optional.of(mongoTx.run(MongoTx.REFERRAL_REWARD, referrer.get(), () -> {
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
      return rewardRepository.findByOrderId(order.getId());
    }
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
   * Credits rewards whose hold has ended. Each is claimed (→ CREDITING) before the wallet credit, so a
   * refund arriving meanwhile sees the claim instead of voiding money already on its way.
   */
  public int releaseDue(int batch) {
    return releaseDuePage(batch).credited();
  }

  /** One page of {@link #releaseDue}: how many due rewards it found and how many it credited. */
  public record ReleaseRun(int seen, int credited) {}

  /**
   * Credits up to {@code batch} rewards whose hold has ended, plus stale CREDITING claims. Each due
   * reward leaves the releasable set when claimed, so calling this again picks up the next page.
   */
  public ReleaseRun releaseDuePage(int batch) {
    Instant now = clock.instant();
    int credited = 0;
    List<ReferralReward> due = rewardRepository.findByStatusInAndHoldUntilLessThanEqual(
        RELEASABLE, now, PageRequest.of(0, batch));
    for (ReferralReward reward : due) {
      Optional<ReferralReward> claimed = claim(reward.getId(), now);
      if (claimed.isPresent() && finishCredit(claimed.get())) {
        credited++;
      }
    }
    for (ReferralReward stuck : rewardRepository.findByStatusAndUpdatedAtBefore(
        ReferralRewardStatus.CREDITING, now.minus(CREDITING_LEASE), PageRequest.of(0, batch))) {
      credited += finishCredit(stuck) ? 1 : 0;
    }
    return new ReleaseRun(due.size(), credited);
  }

  private Optional<ReferralReward> claim(String rewardId, Instant now) {
    Query releasable = new Query(Criteria.where("_id").is(rewardId)
        .and("status").in(RELEASABLE)
        .and("holdUntil").lte(now));
    Update update = new Update().set("status", ReferralRewardStatus.CREDITING).set("updatedAt", now);
    return Optional.ofNullable(mongoTemplate.findAndModify(releasable, update,
        FindAndModifyOptions.options().returnNew(true), ReferralReward.class));
  }

  /** Wallet credit (idempotent per reward), then CREDITING → CREDITED. */
  boolean finishCredit(ReferralReward reward) {
    try {
      walletService.credit(reward.getReferrerShopId(), reward.getRewardAmount(), ShopCreditSource.REFERRAL_REWARD,
          reward.getId(), "Referral reward for order " + reward.getOrderId(), null);
    } catch (RuntimeException e) {
      log.warn("Crediting referral reward {} failed; will retry: {}", reward.getId(), e.getMessage());
      return false;
    }
    Instant now = clock.instant();
    Query crediting = new Query(Criteria.where("_id").is(reward.getId()).and("status").is(ReferralRewardStatus.CREDITING));
    Update update = new Update().set("status", ReferralRewardStatus.CREDITED).set("creditedAt", now).set("updatedAt", now);
    return mongoTemplate.updateFirst(crediting, update, ReferralReward.class).getModifiedCount() > 0;
  }

  /**
   * Undoes the reward for a refunded order (§24): PENDING or APPROVED → VOID; CREDITED → CLAWED_BACK
   * with a wallet clawback. A reward being credited right now is finished first, then clawed back, so
   * a refund racing the hold-release job always ends with the money taken back.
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
