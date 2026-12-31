package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.tx.MongoTx;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ReferralShop;
import com.inventory.plan.domain.model.AddOnVoucher;
import com.inventory.plan.domain.model.BrokerCutType;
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
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerDirectory.BrokerChainInfo;
import com.inventory.user.api.BrokerDirectory.BrokerInfo;
import com.inventory.user.api.BrokerRulesApi;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.api.ShopOwners;
import com.inventory.user.api.ShopOwners.ShopOwner;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BrokerSaleServiceTest {

  @Mock private AddOnVoucherRepository voucherRepository;
  @Mock private PlanRepository planRepository;
  @Mock private BrokerLedgerRepository ledger;
  @Mock private BrokerShopLinkRepository links;
  @Mock private BrokerDirectory brokerDirectory;
  @Mock private BrokerRulesApi rulesApi;
  @Mock private ShopOwners shopOwners;
  @Mock private ShopPort shopPort;
  @Mock private ReferralAttributionService attributionService;
  @Mock private MongoTx mongoTx;
  @Mock private PlanTransactionRepository transactions;
  @InjectMocks private BrokerSaleService service;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());
    AddOnVoucher voucher = AddOnVoucher.builder().code("VC").brokerId("g").planCode("STARTER").build();
    when(voucherRepository.findByCode("VC")).thenReturn(Optional.of(voucher));
    Plan plan = new Plan();
    plan.setCode("STARTER");
    plan.setPrice(new BigDecimal("7999"));
    plan.setBasePrice(new BigDecimal("5000"));
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan));
    when(brokerDirectory.find("g")).thenReturn(Optional.of(
        new BrokerInfo("g", BrokerStatus.APPROVED, "G", "c", List.of("p", "c"))));
    chain("p@x.in", "9000000001", "c@x.in", "9000000002", "g@x.in", "9000000003");
    when(rulesApi.poolRuleOf("p")).thenReturn(Optional.of(new PoolRule(pct("100"), pct("10"), pct("20"))));
    when(rulesApi.commissionRuleOf("c")).thenReturn(Optional.of(new CommissionRule(pct("20"), pct("20"), pct("50"))));
    when(rulesApi.commissionRuleOf("g")).thenReturn(Optional.of(new CommissionRule(pct("30"), pct("20"), pct("20"))));
    when(shopOwners.ownersOf(any())).thenReturn(Map.of("shop1",
        new ShopOwner("u1", "Owner", "98 1111 1111", "owner@shop.in")));
    when(links.findByShopId("shop1")).thenReturn(Optional.empty());
    when(links.insert(any(BrokerShopLink.class))).thenAnswer(inv -> inv.getArgument(0));
  }

  private static BigDecimal pct(String v) {
    return new BigDecimal(v).setScale(2);
  }

  private void chain(String pe, String pp, String ce, String cp, String ge, String gp) {
    when(brokerDirectory.chainOf("g")).thenReturn(List.of(
        new BrokerChainInfo("p", BrokerStatus.APPROVED, pe, pp),
        new BrokerChainInfo("c", BrokerStatus.APPROVED, ce, cp),
        new BrokerChainInfo("g", BrokerStatus.APPROVED, ge, gp)));
  }

  private static PlanPaymentOrder order() {
    PlanPaymentOrder o = new PlanPaymentOrder();
    o.setId("o1");
    o.setShopId("shop1");
    o.setPlanCode("STARTER");
    o.setGstRatePercent(BigDecimal.ZERO);
    o.setItems(List.of(OrderLine.builder().type("PLAN").code("STARTER").lineTotal(new BigDecimal("7000.00"))
        .voucherCode("VC").build()));
    return o;
  }

  @SuppressWarnings("unchecked")
  private List<BrokerLedgerRow> insertedRows() {
    ArgumentCaptor<List<BrokerLedgerRow>> captor = ArgumentCaptor.forClass(List.class);
    verify(ledger).insert(captor.capture());
    return captor.getValue();
  }

  private static BrokerLedgerRow row(List<BrokerLedgerRow> rows, String broker, BrokerPart part) {
    return rows.stream().filter(r -> r.getBrokerId().equals(broker) && r.getPart() == part).findFirst().orElseThrow();
  }

  @Test
  void aBrokerVoucherOrderCreatesTheLinkAndThreeRowsPerChainMember() {
    service.recordForOrder(order());

    List<BrokerLedgerRow> rows = insertedRows();
    assertThat(rows).hasSize(9);
    assertThat(row(rows, "g", BrokerPart.MARGIN).getAmount()).isEqualByComparingTo("1400.00");
    assertThat(row(rows, "c", BrokerPart.TRAINING).getAmount()).isEqualByComparingTo("100.00");
    assertThat(row(rows, "p", BrokerPart.PAYMENT).getAmount()).isEqualByComparingTo("20.00");
    assertThat(row(rows, "g", BrokerPart.MARGIN).getState()).isEqualTo(BrokerRowState.AVAILABLE);
    assertThat(row(rows, "g", BrokerPart.PAYMENT).getState()).isEqualTo(BrokerRowState.AVAILABLE);
    assertThat(row(rows, "g", BrokerPart.TRAINING).getState()).isEqualTo(BrokerRowState.HELD_TRAINING);
    assertThat(rows).allSatisfy(r -> {
      assertThat(r.getOrderId()).isEqualTo("o1");
      assertThat(r.getShopId()).isEqualTo("shop1");
      assertThat(r.getKind()).isEqualTo(BrokerRowKind.SALE);
    });
    assertThat(rows.stream().filter(r -> r.getSnapshot() != null)).hasSize(1);
    ArgumentCaptor<BrokerShopLink> link = ArgumentCaptor.forClass(BrokerShopLink.class);
    verify(links).insert(link.capture());
    assertThat(link.getValue().getShopId()).isEqualTo("shop1");
    assertThat(link.getValue().getBrokerId()).isEqualTo("g");
    assertThat(link.getValue().getVoucherCode()).isEqualTo("VC");
    assertThat(link.getValue().isSelfSale()).isFalse();
    verify(mongoTx).run(eq(MongoTx.BROKER_SALE), eq("shop1"), any(Supplier.class));
    verify(attributionService).supersede("shop1");
  }

  @Test
  void replayOfTheSameOrderInsertsNothing() {
    when(links.findByShopId("shop1")).thenReturn(Optional.of(BrokerShopLink.builder().shopId("shop1").orderId("o1").build()));

    service.recordForOrder(order());

    verify(links, never()).insert(any(BrokerShopLink.class));
    verifyNoInteractions(ledger);
    verify(attributionService).supersede("shop1");
  }

  @Test
  void aSecondPaidOrderOfAShopLinkedByAnotherOrderPaysNothing() {
    when(links.findByShopId("shop1")).thenReturn(Optional.of(BrokerShopLink.builder().shopId("shop1").orderId("o0").build()));

    service.recordForOrder(order());

    verify(links, never()).insert(any(BrokerShopLink.class));
    verifyNoInteractions(ledger);
    verify(attributionService, never()).supersede(any());
  }

  @Test
  void anOrderWithoutABrokerVoucherTouchesNothing() {
    when(voucherRepository.findByCode("VC")).thenReturn(Optional.of(AddOnVoucher.builder().code("VC").build()));

    service.recordForOrder(order());

    verifyNoInteractions(ledger, links, mongoTx, attributionService);
  }

  @Test
  void anAddOnOnlyOrderTouchesNothing() {
    PlanPaymentOrder o = order();
    o.setAddOnOnly(true);

    service.recordForOrder(o);

    verifyNoInteractions(ledger, links, mongoTx, voucherRepository);
  }

  @Test
  void aRejectedBrokerEarnsNothing() {
    when(brokerDirectory.find("g")).thenReturn(Optional.of(
        new BrokerInfo("g", BrokerStatus.REJECTED, "G", "c", List.of("p", "c"))));

    service.recordForOrder(order());

    verifyNoInteractions(ledger, mongoTx);
  }

  @Test
  void aSuspendedBrokerStillEarns() {
    when(brokerDirectory.find("g")).thenReturn(Optional.of(
        new BrokerInfo("g", BrokerStatus.SUSPENDED, "G", "c", List.of("p", "c"))));

    service.recordForOrder(order());

    assertThat(insertedRows()).hasSize(9);
  }

  @Test
  void aSelfSaleBySellerEmailHoldsEveryRowForReview() {
    chain("p@x.in", "9000000001", "c@x.in", "9000000002", " Owner@Shop.in ", "9000000003");

    service.recordForOrder(order());

    assertThat(insertedRows()).allSatisfy(r -> assertThat(r.getState()).isEqualTo(BrokerRowState.HELD_REVIEW));
    ArgumentCaptor<BrokerShopLink> link = ArgumentCaptor.forClass(BrokerShopLink.class);
    verify(links).insert(link.capture());
    assertThat(link.getValue().isSelfSale()).isTrue();
  }

  @Test
  void aSelfSaleThroughAGrandparentIsCaught() {
    chain("owner@shop.in", "9000000001", "c@x.in", "9000000002", "g@x.in", "9000000003");

    service.recordForOrder(order());

    assertThat(insertedRows()).allSatisfy(r -> assertThat(r.getState()).isEqualTo(BrokerRowState.HELD_REVIEW));
  }

  @Test
  void aPhoneOnlyMatchIsCaughtWhateverTheFormatting() {
    chain("p@x.in", "9000000001", "c@x.in", "+91 98111-11111", "g@x.in", "9000000003");

    service.recordForOrder(order());

    assertThat(insertedRows()).allSatisfy(r -> assertThat(r.getState()).isEqualTo(BrokerRowState.HELD_REVIEW));
  }

  @Test
  void theShopsOwnContactDetailsAreCheckedToo() {
    when(shopOwners.ownersOf(any())).thenReturn(Map.of());
    when(shopPort.getReferralShop("shop1")).thenReturn(Optional.of(
        new ReferralShop("shop1", "Shop", "SK-X", "g@x.in", null)));

    service.recordForOrder(order());

    assertThat(insertedRows()).allSatisfy(r -> assertThat(r.getState()).isEqualTo(BrokerRowState.HELD_REVIEW));
  }

  @Test
  void aFailingRowInsertPropagatesOutOfTheTransaction() {
    when(ledger.insert(anyList())).thenThrow(new IllegalStateException("db down"));

    assertThatThrownBy(() -> service.recordForOrder(order())).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aRaceLostOnTheLinkIsTreatedAsAlreadyRecorded() {
    when(links.insert(any(BrokerShopLink.class))).thenThrow(new DuplicateKeyException("dup"));

    assertThatCode(() -> service.recordForOrder(order())).doesNotThrowAnyException();
    verify(ledger, never()).insert(anyList());
  }

  @Test
  void anOrderPaidInFullByVoucherPaysNothing() {
    PlanPaymentOrder o = order();
    o.getItems().get(0).setLineTotal(BigDecimal.ZERO);

    service.recordForOrder(o);

    verifyNoInteractions(ledger, mongoTx);
  }

  @Test
  void walletCreditDoesNotCutBrokerPay() {
    PlanPaymentOrder o = order();
    o.getItems().get(0).setWalletCredit(new BigDecimal("2000.00"));

    service.recordForOrder(o);

    assertThat(insertedRows().stream().map(BrokerLedgerRow::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add))
        .isEqualByComparingTo("3500.00");
  }

  @Test
  void anUpgradeCreditTakenOffThePlanLineCutsWhatTheSaleIsWorth() {
    PlanPaymentOrder o = order();
    o.setUpgradeCredit(new BigDecimal("1000.00"));

    service.recordForOrder(o);

    // S = 7000 - 1000 = 6000, B = 5000: 1000 + 500 + 1000
    assertThat(insertedRows().stream().map(BrokerLedgerRow::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add))
        .isEqualByComparingTo("2500.00");
  }

  @Test
  void aShopThatPaidForAnotherPlanBeforeThisOrderPaysNobody() {
    when(transactions.existsByShopIdAndAmountGreaterThanAndPaymentOrderIdNot("shop1", BigDecimal.ZERO, "o1"))
        .thenReturn(true);

    service.recordForOrder(order());

    verifyNoInteractions(ledger, mongoTx);
    verify(links, never()).insert(any(BrokerShopLink.class));
  }

  @Test
  void aBrokerMissingFromTheChainPaysNobodyAndIsFlaggedLoudly() {
    when(brokerDirectory.chainOf("g")).thenReturn(List.of(
        new BrokerChainInfo("c", BrokerStatus.APPROVED, "c@x.in", "9000000002"),
        new BrokerChainInfo("g", BrokerStatus.APPROVED, "g@x.in", "9000000003")));

    assertThatThrownBy(() -> service.recordForOrder(order())).isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("chain");
    verifyNoInteractions(ledger, mongoTx);
    verify(links, never()).insert(any(BrokerShopLink.class));
  }

  @Test
  @SuppressWarnings("unchecked")
  void theReferralIsSupersededInsideTheSaleTransaction() {
    boolean[] inside = {false};
    boolean[] supersededInside = {false};
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> {
      inside[0] = true;
      Object r = ((Supplier<?>) inv.getArgument(2)).get();
      inside[0] = false;
      return r;
    });
    doAnswer(inv -> {
      supersededInside[0] = inside[0];
      return null;
    }).when(attributionService).supersede("shop1");

    service.recordForOrder(order());

    assertThat(supersededInside[0]).isTrue();
  }

  @Test
  void aFailingSupersedePropagatesSoTheWholeSaleIsRetried() {
    doThrow(new IllegalStateException("db down")).when(attributionService).supersede("shop1");
    assertThatThrownBy(() -> service.recordForOrder(order())).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void gstIsTakenOutOfWhatTheShopPaid() {
    PlanPaymentOrder o = order();
    o.setGstRatePercent(new BigDecimal("18"));
    o.getItems().get(0).setLineTotal(new BigDecimal("7000.00"));
    plan(new BigDecimal("5000"));

    service.recordForOrder(o);

    List<BrokerLedgerRow> rows = insertedRows();
    BigDecimal total = rows.stream().map(BrokerLedgerRow::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    assertThat(total).isEqualByComparingTo("2966.10");
  }

  private void plan(BigDecimal base) {
    Plan plan = new Plan();
    plan.setCode("STARTER");
    plan.setBasePrice(base);
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan));
  }

  /** An admin voucher naming broker g, whose ancestors p and c have rules, on a 2000 HR plan. */
  private AddOnVoucher cutVoucher(BrokerCutType type, String value, String basePrice) {
    AddOnVoucher voucher = AddOnVoucher.builder().code("VC").planCode("STARTER").cutBrokerId("g").cutType(type)
        .cutValue(new BigDecimal(value)).build();
    when(voucherRepository.findByCode("VC")).thenReturn(Optional.of(voucher));
    plan(new BigDecimal(basePrice));
    return voucher;
  }

  private static PlanPaymentOrder cutOrder() {
    PlanPaymentOrder o = order();
    o.setGstRatePercent(new BigDecimal("18"));
    o.setItems(List.of(
        OrderLine.builder().type("PLAN").code("STARTER").lineTotal(new BigDecimal("2000.00")).voucherCode("VC").build(),
        OrderLine.builder().type("ADDON").code("HR_STAFF").lineTotal(new BigDecimal("750.00")).build()));
    return o;
  }

  private void namedBrokerIs(BrokerStatus status) {
    when(brokerDirectory.chainOf("g")).thenReturn(List.of(
        new BrokerChainInfo("p", BrokerStatus.APPROVED, "p@x.in", "9000000001"),
        new BrokerChainInfo("g", status, "g@x.in", "9000000003")));
  }

  @Test
  void aVoucherCutPaysOnlyTheNamedBrokerWithoutAPoolRule() {
    cutVoucher(BrokerCutType.PERCENT, "10", "1410");
    when(rulesApi.poolRuleOf(any())).thenReturn(Optional.empty());

    service.recordForOrder(cutOrder());

    // 10% of 1694.92, so the 750 of extra staff is not in it
    assertThat(insertedRows()).singleElement().satisfies(r -> {
      assertThat(r.getBrokerId()).isEqualTo("g");
      assertThat(r.getPart()).isEqualTo(BrokerPart.VOUCHER_CUT);
      assertThat(r.getKind()).isEqualTo(BrokerRowKind.SALE);
      assertThat(r.getState()).isEqualTo(BrokerRowState.AVAILABLE);
      assertThat(r.getAmount()).isEqualTo("169.49");
      assertThat(r.getOrderId()).isEqualTo("o1");
      assertThat(r.getShopId()).isEqualTo("shop1");
      assertThat(r.getSnapshot()).containsEntry("cutType", BrokerCutType.PERCENT)
          .containsEntry("cutValue", new BigDecimal("10")).containsEntry("cutAmount", new BigDecimal("169.49"))
          .containsEntry("paidInclusive", new BigDecimal("2000.00"));
    });
    ArgumentCaptor<BrokerShopLink> link = ArgumentCaptor.forClass(BrokerShopLink.class);
    verify(links).insert(link.capture());
    assertThat(link.getValue().getBrokerId()).isEqualTo("g");
    assertThat(link.getValue().isSelfSale()).isFalse();
    verify(mongoTx).run(eq(MongoTx.BROKER_SALE), eq("shop1"), any(Supplier.class));
    verify(attributionService).supersede("shop1");
  }

  @Test
  void aBasePriceRaisedAfterCreationLowersTheCut() {
    cutVoucher(BrokerCutType.FLAT, "500", "1411");

    service.recordForOrder(cutOrder());

    assertThat(insertedRows()).singleElement().satisfies(r -> {
      assertThat(r.getAmount()).isEqualTo("499.16");
      assertThat(r.getSnapshot()).containsEntry("cutValue", new BigDecimal("500"))
          .containsEntry("cutMax", new BigDecimal("499.16")).containsEntry("cutAmount", new BigDecimal("499.16"));
    });
  }

  @Test
  void aVoucherCutNeedsTheBrokerApprovedAtTheSale() {
    cutVoucher(BrokerCutType.FLAT, "100", "1410");
    for (BrokerStatus status : List.of(BrokerStatus.PENDING, BrokerStatus.SUSPENDED, BrokerStatus.REJECTED)) {
      namedBrokerIs(status);
      service.recordForOrder(cutOrder());
    }
    when(brokerDirectory.chainOf("g")).thenReturn(List.of());
    service.recordForOrder(cutOrder());

    verifyNoInteractions(ledger, mongoTx, attributionService);
  }

  @Test
  void aVoucherCutIsForTheFirstPaidPlanOnly() {
    cutVoucher(BrokerCutType.FLAT, "100", "1410");
    when(transactions.existsByShopIdAndAmountGreaterThanAndPaymentOrderIdNot("shop1", BigDecimal.ZERO, "o1"))
        .thenReturn(true);

    service.recordForOrder(cutOrder());

    verifyNoInteractions(ledger, mongoTx, attributionService);
  }

  @Test
  void aCutLoweredToZeroWritesNothingAndKeepsTheReferral() {
    cutVoucher(BrokerCutType.FLAT, "100", "2000");

    service.recordForOrder(cutOrder());

    verifyNoInteractions(ledger, mongoTx, attributionService);
    verify(links, never()).insert(any(BrokerShopLink.class));
  }

  @Test
  void aPlanWithoutABasePricePaysNoCut() {
    cutVoucher(BrokerCutType.FLAT, "100", "1410");
    plan(null);

    service.recordForOrder(cutOrder());

    verifyNoInteractions(ledger, mongoTx, attributionService);
  }

  @Test
  void aCutForTheShopsOwnerWaitsForReview() {
    cutVoucher(BrokerCutType.FLAT, "100", "1410");
    chain("p@x.in", "9000000001", "c@x.in", "9000000002", "owner@shop.in", "9000000003");

    service.recordForOrder(cutOrder());

    assertThat(insertedRows()).singleElement()
        .satisfies(r -> assertThat(r.getState()).isEqualTo(BrokerRowState.HELD_REVIEW));
  }

  @Test
  void anAncestorOwningTheShopDoesNotHoldTheCut() {
    cutVoucher(BrokerCutType.FLAT, "100", "1410");
    chain("owner@shop.in", "9000000001", "c@x.in", "9000000002", "g@x.in", "9000000003");

    service.recordForOrder(cutOrder());

    assertThat(insertedRows()).singleElement()
        .satisfies(r -> assertThat(r.getState()).isEqualTo(BrokerRowState.AVAILABLE));
  }

  @Test
  void aCutOrderProcessedTwiceWritesOneRow() {
    cutVoucher(BrokerCutType.FLAT, "100", "1410");
    service.recordForOrder(cutOrder());
    when(links.findByShopId("shop1"))
        .thenReturn(Optional.of(BrokerShopLink.builder().shopId("shop1").orderId("o1").build()));

    service.recordForOrder(cutOrder());

    assertThat(insertedRows()).hasSize(1);
  }

  @Test
  void anUpgradeCreditIsNotMoneyPaidForTheCutEither() {
    cutVoucher(BrokerCutType.PERCENT, "10", "500");
    PlanPaymentOrder o = cutOrder();
    o.setUpgradeCredit(new BigDecimal("1000.00"));

    service.recordForOrder(o);

    assertThat(insertedRows()).singleElement().satisfies(r -> assertThat(r.getAmount()).isEqualTo("84.75"));
  }
}
