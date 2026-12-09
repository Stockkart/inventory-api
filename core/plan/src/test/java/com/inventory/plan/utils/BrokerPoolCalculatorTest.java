package com.inventory.plan.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.plan.utils.BrokerPoolCalculator.ChainNode;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import java.math.BigDecimal;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class BrokerPoolCalculatorTest {

  private static final PoolRule POOL = new PoolRule(pct("100"), pct("10"), pct("20"));
  /** Chain P (top) -> C -> G (seller); each rule is the one its parent set. */
  private static final List<ChainNode> CHAIN = List.of(
      new ChainNode("P", null),
      new ChainNode("C", new CommissionRule(pct("20"), pct("20"), pct("50"))),
      new ChainNode("G", new CommissionRule(pct("30"), pct("20"), pct("20"))));

  private static BigDecimal pct(String v) {
    return new BigDecimal(v).setScale(2);
  }

  private static BigDecimal d(String v) {
    return new BigDecimal(v);
  }

  private static BigDecimal brokerTotal(BrokerPoolCalculator.BrokerShare share) {
    return share.margin().add(share.payment()).add(share.training());
  }

  private static BigDecimal total(List<BrokerPoolCalculator.BrokerShare> shares) {
    return shares.stream().map(s -> s.margin().add(s.payment()).add(s.training()))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  @Test
  void specWorkedExampleAtRateZero() {
    List<BrokerPoolCalculator.BrokerShare> shares =
        BrokerPoolCalculator.split(d("7000"), d("5000"), POOL, CHAIN);

    assertThat(shares).extracting(BrokerPoolCalculator.BrokerShare::brokerId).containsExactly("P", "C", "G");
    assertShare(shares.get(2), "1400.00", "400.00", "800.00");
    assertShare(shares.get(1), "480.00", "80.00", "100.00");
    assertShare(shares.get(0), "120.00", "20.00", "100.00");
    assertThat(total(shares)).isEqualByComparingTo("3500.00");
  }

  @Test
  void specWorkedExampleAtEighteenPercentGivesPoolOf2966Point10() {
    BigDecimal s = BrokerPoolCalculator.exGst(d("7000"), d("18"));
    BigDecimal b = BrokerPoolCalculator.exGst(d("5000"), d("18"));

    assertThat(s).isEqualByComparingTo("5932.20");
    assertThat(b).isEqualByComparingTo("4237.29");
    List<BrokerPoolCalculator.BrokerShare> shares = BrokerPoolCalculator.split(s, b, POOL, CHAIN);
    assertThat(total(shares)).isEqualByComparingTo("2966.10");
    // 84.745 in the payment part of C rounds half up to 84.75; the three brokers' totals (G, C, P)
    assertThat(brokerTotal(shares.get(2))).isEqualByComparingTo("2203.39");
    assertThat(brokerTotal(shares.get(1))).isEqualByComparingTo("559.32");
    assertThat(brokerTotal(shares.get(0))).isEqualByComparingTo("203.39");
  }

  @Test
  void exGstOfOneHundredEighteenAtEighteenIsOneHundred() {
    assertThat(BrokerPoolCalculator.exGst(d("118.00"), d("18"))).isEqualByComparingTo("100.00");
  }

  @Test
  void sharesAlwaysAddUpToThePoolToThePaisa() {
    Random random = new Random(42);
    for (int i = 0; i < 50; i++) {
      BigDecimal b = BigDecimal.valueOf(1000 + random.nextInt(9000), 2).add(BigDecimal.valueOf(random.nextInt(5000)));
      BigDecimal s = b.add(BigDecimal.valueOf(random.nextInt(900000), 2));
      PoolRule pool = new PoolRule(pct("" + random.nextInt(101)), pct("" + random.nextInt(51)),
          pct("" + random.nextInt(51)));
      List<ChainNode> chain = List.of(new ChainNode("a", null),
          new ChainNode("b", new CommissionRule(pct("" + random.nextInt(101)), pct("" + random.nextInt(101)),
              pct("" + random.nextInt(101)))),
          new ChainNode("c", new CommissionRule(pct("" + random.nextInt(101)), pct("" + random.nextInt(101)),
              pct("" + random.nextInt(101)))));
      BigDecimal poolTotal = BrokerPoolCalculator.pool(s, b, pool).total();

      assertThat(total(BrokerPoolCalculator.split(s, b, pool, chain))).isEqualByComparingTo(poolTotal);
    }
  }

  @Test
  void marginIsZeroWhenSaleIsBelowBaseAndNothingIsNegative() {
    List<BrokerPoolCalculator.BrokerShare> shares =
        BrokerPoolCalculator.split(d("4000"), d("5000"), POOL, CHAIN);

    assertThat(shares).allSatisfy(s -> {
      assertThat(s.margin()).isEqualByComparingTo("0");
      assertThat(s.payment().signum()).isGreaterThanOrEqualTo(0);
      assertThat(s.training().signum()).isGreaterThanOrEqualTo(0);
    });
    assertThat(total(shares)).isEqualByComparingTo("1500.00");
  }

  @Test
  void poolIsCappedAtWhatWasPaid() {
    PoolRule greedy = new PoolRule(pct("100"), pct("60"), pct("60"));

    assertThat(total(BrokerPoolCalculator.split(d("4000"), d("5000"), greedy, CHAIN))).isEqualByComparingTo("4000.00");
  }

  @Test
  void aTopLevelSellerGetsEverything() {
    List<BrokerPoolCalculator.BrokerShare> shares =
        BrokerPoolCalculator.split(d("7000"), d("5000"), POOL, List.of(new ChainNode("P", null)));

    assertThat(shares).hasSize(1);
    assertShare(shares.get(0), "2000.00", "500.00", "1000.00");
  }

  @Test
  void zeroCutPassesNothingUpAndFullCutPassesAll() {
    CommissionRule zero = new CommissionRule(pct("0"), pct("0"), pct("0"));
    CommissionRule full = new CommissionRule(pct("100"), pct("100"), pct("100"));

    List<BrokerPoolCalculator.BrokerShare> none =
        BrokerPoolCalculator.split(d("7000"), d("5000"), POOL, List.of(new ChainNode("P", null), new ChainNode("C", zero)));
    List<BrokerPoolCalculator.BrokerShare> all =
        BrokerPoolCalculator.split(d("7000"), d("5000"), POOL, List.of(new ChainNode("P", null), new ChainNode("C", full)));

    assertShare(none.get(0), "0.00", "0.00", "0.00");
    assertShare(none.get(1), "2000.00", "500.00", "1000.00");
    assertShare(all.get(0), "2000.00", "500.00", "1000.00");
    assertShare(all.get(1), "0.00", "0.00", "0.00");
  }

  private static void assertShare(BrokerPoolCalculator.BrokerShare share, String margin, String payment, String training) {
    assertThat(share.margin()).isEqualByComparingTo(margin);
    assertThat(share.payment()).isEqualByComparingTo(payment);
    assertThat(share.training()).isEqualByComparingTo(training);
  }
}
