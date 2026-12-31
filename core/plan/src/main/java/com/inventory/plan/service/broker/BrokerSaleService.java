package com.inventory.plan.service.broker;

import com.inventory.common.tx.MongoTx;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ReferralShop;
import com.inventory.plan.domain.model.AddOnVoucher;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import com.inventory.plan.domain.model.BrokerShopLink;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.repository.AddOnVoucherRepository;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import com.inventory.plan.domain.repository.BrokerShopLinkRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.service.referral.ReferralAttributionService;
import com.inventory.plan.utils.BrokerCutCalculator;
import com.inventory.plan.utils.BrokerCutCalculator.BrokerCut;
import com.inventory.plan.utils.BrokerPoolCalculator;
import com.inventory.plan.utils.BrokerPoolCalculator.BrokerShare;
import com.inventory.plan.utils.BrokerPoolCalculator.ChainNode;
import com.inventory.plan.utils.constants.PricingConstants;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerDirectory.BrokerChainInfo;
import com.inventory.user.api.BrokerRulesApi;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.api.ShopOwners;
import com.inventory.user.api.ShopOwners.ShopOwner;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Pays the broker chain for a shop's first paid plan bought with a broker's voucher (spec 8.4, 8.5,
 * 8.7), or only the named broker when an admin's HR plan voucher carries a cut. The shop's link and every
 * ledger row are written in one transaction; the unique indexes on the link (per shop) and on
 * {@code (orderId, brokerId, part)} make a replay or a race write nothing twice.
 */
@Slf4j
@Service
public class BrokerSaleService {

  @Autowired
  private AddOnVoucherRepository voucherRepository;
  @Autowired
  private PlanRepository planRepository;
  @Autowired
  private BrokerLedgerRepository ledger;
  @Autowired
  private BrokerShopLinkRepository links;
  @Autowired
  private BrokerDirectory brokerDirectory;
  @Autowired
  private BrokerRulesApi rulesApi;
  @Autowired
  private ShopOwners shopOwners;
  @Autowired
  private ShopPort shopPort;
  @Autowired
  private ReferralAttributionService attributionService;
  @Autowired
  private PlanTransactionRepository transactions;
  @Autowired
  private MongoTx mongoTx;

  @Value("${plan.gst-rate-percent:18}")
  BigDecimal defaultGstRatePercent = new BigDecimal("18");

  Clock clock = Clock.systemUTC();

  public void recordForOrder(PlanPaymentOrder order) {
    if (order.isAddOnOnly() || order.getItems() == null) {
      return;
    }
    Optional<OrderLine> planLine = order.getItems().stream()
        .filter(l -> PricingConstants.ITEM_TYPE_PLAN.equals(l.getType()) && l.getVoucherCode() != null).findFirst();
    Optional<AddOnVoucher> voucher = planLine.flatMap(l -> voucherRepository.findByCode(l.getVoucherCode()));
    if (voucher.isEmpty() || (voucher.get().getBrokerId() == null && voucher.get().getCutBrokerId() == null)) {
      return;
    }
    Optional<BrokerShopLink> existing = links.findByShopId(order.getShopId());
    if (existing.isPresent()) {
      if (order.getId().equals(existing.get().getOrderId())) {
        attributionService.supersede(order.getShopId());
      } else {
        log.info("Shop {} is already linked to a broker; order {} pays no broker", order.getShopId(), order.getId());
      }
      return;
    }
    if (transactions.existsByShopIdAndAmountGreaterThanAndPaymentOrderIdNot(order.getShopId(), BigDecimal.ZERO,
        order.getId())) {
      log.info("Shop {} paid for a plan before order {}; no broker is paid (first paid plan only)",
          order.getShopId(), order.getId());
      return;
    }
    Sale sale = voucher.get().getCutBrokerId() != null
        ? prepareCut(order, planLine.get(), voucher.get())
        : prepare(order, planLine.get(), voucher.get());
    if (sale == null) {
      return;
    }
    try {
      mongoTx.run(MongoTx.BROKER_SALE, order.getShopId(), () -> {
        links.insert(sale.link());
        ledger.insert(sale.rows());
        attributionService.supersede(order.getShopId());
        return null;
      });
    } catch (DuplicateKeyException e) {
      log.info("Broker sale for order {} was already recorded or lost the race for shop {}", order.getId(),
          order.getShopId());
    }
  }

  private record Sale(BrokerShopLink link, List<BrokerLedgerRow> rows) {}

  /**
   * An HR plan voucher's cut: one row for the named broker, nothing for brokers above it, no training hold
   * and no pool rule. A cut the plan's price no longer has room for is lowered to what fits.
   */
  private Sale prepareCut(PlanPaymentOrder order, OrderLine planLine, AddOnVoucher voucher) {
    String brokerId = voucher.getCutBrokerId();
    Optional<BrokerChainInfo> broker = brokerDirectory.chainOf(brokerId).stream()
        .filter(b -> brokerId.equals(b.brokerId())).findFirst();
    Optional<Plan> plan = planRepository.findByCode(order.getPlanCode());
    if (broker.isEmpty() || broker.get().status() != BrokerStatus.APPROVED || plan.isEmpty()
        || plan.get().getBasePrice() == null) {
      log.info("Order {} pays no voucher cut (broker status {})", order.getId(),
          broker.map(BrokerChainInfo::status).orElse(null));
      return null;
    }
    BigDecimal paid = paidForPlan(order, planLine);
    BigDecimal rate = gstRate(order);
    BrokerCut cut = BrokerCutCalculator.cut(voucher.getCutType(), voucher.getCutValue(), paid,
        plan.get().getBasePrice(), rate);
    if (cut.amount().signum() == 0) {
      log.info("Order {} pays no voucher cut: no room above the base price (paid {})", order.getId(), paid);
      return null;
    }
    boolean selfSale = isSelfSale(order.getShopId(), List.of(broker.get()));
    Map<String, Object> snapshot = saleSnapshot(order, plan.get(), paid, rate);
    snapshot.put("cutType", voucher.getCutType());
    snapshot.put("cutValue", voucher.getCutValue());
    snapshot.put("cutMax", cut.max());
    snapshot.put("cutAmount", cut.amount());
    List<BrokerLedgerRow> rows = new ArrayList<>();
    addRow(rows, order, brokerId, BrokerPart.VOUCHER_CUT, cut.amount(), selfSale);
    return sale(order, voucher, brokerId, selfSale, snapshot, rows);
  }

  /** The link and rows to write, or null (logged) when the sale pays nobody. */
  private Sale prepare(PlanPaymentOrder order, OrderLine planLine, AddOnVoucher voucher) {
    String sellerId = voucher.getBrokerId();
    Optional<BrokerStatus> status = brokerDirectory.find(sellerId).map(b -> b.status());
    Optional<Plan> plan = planRepository.findByCode(order.getPlanCode());
    BigDecimal paid = paidForPlan(order, planLine);
    if (status.isEmpty() || status.get() == BrokerStatus.REJECTED || plan.isEmpty()
        || plan.get().getBasePrice() == null || paid.signum() <= 0) {
      log.info("Order {} pays no broker (seller status {}, paid {})", order.getId(), status.orElse(null), paid);
      return null;
    }
    List<BrokerChainInfo> chain = brokerDirectory.chainOf(sellerId);
    List<String> expected = new ArrayList<>(brokerDirectory.find(sellerId).map(b -> b.ancestorIds()).orElse(List.of()));
    expected.add(sellerId);
    if (!chain.stream().map(BrokerChainInfo::brokerId).toList().equals(expected)) {
      // a missing broker would shift the pool rule and the splits onto the wrong people
      String message = "Order " + order.getId() + ": the chain of broker " + sellerId + " is incomplete (found "
          + chain.stream().map(BrokerChainInfo::brokerId).toList() + ", expected " + expected + "); no broker is paid";
      log.error(message);
      throw new IllegalStateException(message);
    }
    Optional<PoolRule> pool = rulesApi.poolRuleOf(chain.get(0).brokerId());
    List<ChainNode> nodes = new ArrayList<>();
    Map<String, Object> cuts = new LinkedHashMap<>();
    for (int i = 0; i < chain.size(); i++) {
      String id = chain.get(i).brokerId();
      Optional<CommissionRule> rule = i == 0 ? Optional.empty() : rulesApi.commissionRuleOf(id);
      if (i > 0 && rule.isEmpty()) {
        log.error("Order {}: broker {} has no commission rule; no broker is paid and an operator must look",
            order.getId(), id);
        return null;
      }
      nodes.add(new ChainNode(id, rule.orElse(null)));
      cuts.put(id, rule.orElse(null));
    }
    if (pool.isEmpty()) {
      log.error("Order {}: top broker {} has no pool rule; no broker is paid and an operator must look",
          order.getId(), chain.get(0).brokerId());
      return null;
    }
    BigDecimal rate = gstRate(order);
    BigDecimal s = BrokerPoolCalculator.exGst(paid, rate);
    BigDecimal b = BrokerPoolCalculator.exGst(plan.get().getBasePrice(), rate);
    List<BrokerShare> shares = BrokerPoolCalculator.split(s, b, pool.get(), nodes);
    boolean selfSale = isSelfSale(order.getShopId(), chain);

    Map<String, Object> snapshot = saleSnapshot(order, plan.get(), paid, rate);
    snapshot.put("poolRule", pool.get());
    snapshot.put("commissionRules", cuts);
    snapshot.put("chain", nodes.stream().map(ChainNode::brokerId).toList());

    List<BrokerLedgerRow> rows = new ArrayList<>();
    for (BrokerShare share : shares) {
      addRow(rows, order, share.brokerId(), BrokerPart.MARGIN, share.margin(), selfSale);
      addRow(rows, order, share.brokerId(), BrokerPart.PAYMENT, share.payment(), selfSale);
      addRow(rows, order, share.brokerId(), BrokerPart.TRAINING, share.training(), selfSale);
    }
    if (rows.isEmpty()) {
      return null;
    }
    return sale(order, voucher, sellerId, selfSale, snapshot, rows);
  }

  /**
   * Spec 2.4: the plan line after the voucher; wallet credit never cuts broker pay. An upgrade credit is
   * money the shop did not pay for this line.
   */
  private static BigDecimal paidForPlan(PlanPaymentOrder order, OrderLine planLine) {
    BigDecimal lineTotal = nz(planLine.getLineTotal());
    return lineTotal.subtract(nz(order.getUpgradeCredit()).min(lineTotal));
  }

  private BigDecimal gstRate(PlanPaymentOrder order) {
    return order.getGstRatePercent() != null ? order.getGstRatePercent() : defaultGstRatePercent;
  }

  private static Map<String, Object> saleSnapshot(PlanPaymentOrder order, Plan plan, BigDecimal paid, BigDecimal rate) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("sExGst", BrokerPoolCalculator.exGst(paid, rate));
    snapshot.put("bExGst", BrokerPoolCalculator.exGst(plan.getBasePrice(), rate));
    snapshot.put("paidInclusive", paid);
    snapshot.put("listPrice", plan.getPrice());
    snapshot.put("gstRatePercent", rate);
    snapshot.put("pricingVersion", order.getPricingVersion());
    return snapshot;
  }

  private Sale sale(PlanPaymentOrder order, AddOnVoucher voucher, String brokerId, boolean selfSale,
      Map<String, Object> snapshot, List<BrokerLedgerRow> rows) {
    rows.get(0).setSnapshot(snapshot);
    BrokerShopLink link = BrokerShopLink.builder().shopId(order.getShopId()).brokerId(brokerId)
        .orderId(order.getId()).voucherCode(voucher.getCode()).selfSale(selfSale).snapshot(snapshot)
        .createdAt(clock.instant()).build();
    return new Sale(link, rows);
  }

  private void addRow(List<BrokerLedgerRow> rows, PlanPaymentOrder order, String brokerId, BrokerPart part,
      BigDecimal amount, boolean selfSale) {
    if (amount.signum() == 0) {
      return;
    }
    BrokerRowState state = selfSale ? BrokerRowState.HELD_REVIEW
        : part == BrokerPart.TRAINING ? BrokerRowState.HELD_TRAINING : BrokerRowState.AVAILABLE;
    rows.add(BrokerLedgerRow.builder().orderId(order.getId()).shopId(order.getShopId()).brokerId(brokerId)
        .part(part).kind(BrokerRowKind.SALE).amount(amount).state(state).createdAt(clock.instant())
        .createdByType(BrokerLedgerRow.ACTOR_SYSTEM).build());
  }

  /**
   * The shop's owner or contact matches one of {@code brokers} (a seller and those above it, or a cut's
   * broker), by email or phone.
   */
  private boolean isSelfSale(String shopId, List<BrokerChainInfo> brokers) {
    Set<String> emails = new HashSet<>();
    Set<String> phones = new HashSet<>();
    ShopOwner owner = shopOwners.ownersOf(List.of(shopId)).get(shopId);
    if (owner != null) {
      collect(emails, phones, owner.email(), owner.phone());
    }
    Optional<ReferralShop> shop = shopPort.getReferralShop(shopId);
    shop.ifPresent(s -> collect(emails, phones, s.contactEmail(), s.contactPhone()));
    return brokers.stream().anyMatch(b -> {
      String email = ReferralAttributionService.normaliseEmail(b.email());
      String phone = ReferralAttributionService.normalisePhone(b.phone());
      return (email != null && emails.contains(email)) || (phone != null && phones.contains(phone));
    });
  }

  private static void collect(Set<String> emails, Set<String> phones, String email, String phone) {
    String e = ReferralAttributionService.normaliseEmail(email);
    String p = ReferralAttributionService.normalisePhone(phone);
    if (e != null) {
      emails.add(e);
    }
    if (p != null) {
      phones.add(p);
    }
  }

  private static BigDecimal nz(BigDecimal v) {
    return v == null ? BigDecimal.ZERO : v;
  }
}
