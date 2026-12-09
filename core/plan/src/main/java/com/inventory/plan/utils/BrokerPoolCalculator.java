package com.inventory.plan.utils;

import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The broker pool of one sale and its split up the chain (spec 2.1 to 2.4). Pure money maths, no I/O.
 * Every amount is rounded to paise HALF_UP once; a parent's take is rounded and the child keeps the
 * rest, so the shares always add up to the pool exactly.
 */
public final class BrokerPoolCalculator {

  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  private static final BigDecimal ZERO = new BigDecimal("0.00");

  private BrokerPoolCalculator() {}

  /** One broker of the chain, top to seller; {@code rule} is what its parent takes from it (null for the top). */
  public record ChainNode(String brokerId, CommissionRule rule) {}

  public record BrokerShare(String brokerId, BigDecimal margin, BigDecimal payment, BigDecimal training) {}

  public record Pool(BigDecimal margin, BigDecimal payment, BigDecimal training) {
    public BigDecimal total() {
      return margin.add(payment).add(training);
    }
  }

  /** GST taken out of a tax-inclusive amount, to paise (HALF_UP). */
  public static BigDecimal exGst(BigDecimal inclusive, BigDecimal ratePercent) {
    return PlanGstUtils.splitInclusive(inclusive, ratePercent).taxable();
  }

  /**
   * margin = (S - B) x marginPct (0 when S is below B), payment = B x paymentBonusPct, training = B x
   * trainingBonusPct. The pool never exceeds S: any excess comes off training, then payment, then margin.
   */
  public static Pool pool(BigDecimal sExGst, BigDecimal bExGst, PoolRule rule) {
    BigDecimal margin = pct(sExGst.subtract(bExGst).max(ZERO), rule.marginPct());
    BigDecimal payment = pct(bExGst, rule.paymentBonusPct());
    BigDecimal training = pct(bExGst, rule.trainingBonusPct());
    BigDecimal excess = margin.add(payment).add(training).subtract(sExGst.max(ZERO)).max(ZERO);
    BigDecimal cutTraining = excess.min(training);
    training = training.subtract(cutTraining);
    excess = excess.subtract(cutTraining);
    BigDecimal cutPayment = excess.min(payment);
    payment = payment.subtract(cutPayment);
    margin = margin.subtract(excess.subtract(cutPayment));
    return new Pool(margin, payment, training);
  }

  /**
   * Splits the pool up {@code chainTopToSeller}. The seller starts with each whole part; each broker's
   * parent takes its rule's cut of everything that broker holds, and the broker keeps the rest. Returns
   * what each broker keeps, in chain order.
   */
  public static List<BrokerShare> split(BigDecimal sExGst, BigDecimal bExGst, PoolRule rule,
      List<ChainNode> chainTopToSeller) {
    Pool pool = pool(sExGst, bExGst, rule);
    BigDecimal heldMargin = pool.margin();
    BigDecimal heldPayment = pool.payment();
    BigDecimal heldTraining = pool.training();
    List<BrokerShare> shares = new ArrayList<>();
    for (int i = chainTopToSeller.size() - 1; i >= 0; i--) {
      ChainNode node = chainTopToSeller.get(i);
      CommissionRule cut = node.rule();
      BigDecimal takeMargin = i == 0 || cut == null ? ZERO : pct(heldMargin, cut.marginCut());
      BigDecimal takePayment = i == 0 || cut == null ? ZERO : pct(heldPayment, cut.paymentCut());
      BigDecimal takeTraining = i == 0 || cut == null ? ZERO : pct(heldTraining, cut.trainingCut());
      shares.add(new BrokerShare(node.brokerId(), heldMargin.subtract(takeMargin), heldPayment.subtract(takePayment),
          heldTraining.subtract(takeTraining)));
      heldMargin = takeMargin;
      heldPayment = takePayment;
      heldTraining = takeTraining;
    }
    Collections.reverse(shares);
    return shares;
  }

  private static BigDecimal pct(BigDecimal amount, BigDecimal percent) {
    return amount.multiply(percent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
  }
}
