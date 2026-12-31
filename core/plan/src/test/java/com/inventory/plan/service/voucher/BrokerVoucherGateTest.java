package com.inventory.plan.service.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.plan.domain.model.AddOnVoucher;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.VoucherRejection;
import com.inventory.plan.domain.model.VoucherTarget;
import com.inventory.plan.domain.model.VoucherType;
import com.inventory.plan.domain.model.BrokerShopLink;
import com.inventory.plan.domain.repository.BrokerShopLinkRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.exception.VoucherRejectedException;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerDirectory.BrokerInfo;
import com.inventory.user.api.BrokerRulesApi;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.api.SellRight;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BrokerVoucherGateTest {

  @Mock private BrokerDirectory brokerDirectory;
  @Mock private BrokerRulesApi brokerRulesApi;
  @Mock private PlanRepository planRepository;
  @Mock private BrokerShopLinkRepository linkRepository;
  @Mock private PlanTransactionRepository transactions;
  @InjectMocks private BrokerVoucherGate gate;

  @BeforeEach
  void setUp() {
    Plan plan = new Plan();
    plan.setCode("STARTER");
    plan.setPlanName("Starter");
    plan.setPrice(new BigDecimal("7000.00"));
    plan.setBasePrice(new BigDecimal("5000.00"));
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan));
    status(BrokerStatus.APPROVED);
    // room is 2000 (7000 - 5000); 100% of the room is 2000, 28.57% of the price
    rights(new SellRight("STARTER", new BigDecimal("100.00")));
  }

  private void status(BrokerStatus status) {
    when(brokerDirectory.find("b1")).thenReturn(Optional.of(new BrokerInfo("b1", status, "Secret Name", null, List.of())));
  }

  private void rights(SellRight... rights) {
    when(brokerRulesApi.effectiveSellRights("b1")).thenReturn(List.of(rights));
  }

  private static AddOnVoucher voucher(String percent) {
    return AddOnVoucher.builder().code("STA-X").brokerId("b1").target(VoucherTarget.PLAN).planCode("STARTER")
        .type(VoucherType.PERCENT_OFF).value(new BigDecimal(percent)).build();
  }

  private void assertBlocked(AddOnVoucher v) {
    assertThatThrownBy(() -> gate.requireSellable(v, "shop1")).isInstanceOfSatisfying(VoucherRejectedException.class, e -> {
      assertThat(e.getReason()).isEqualTo(VoucherRejection.NOT_APPLICABLE_TO_CART);
      assertThat(e.getMessage()).isEqualTo("Voucher STA-X cannot be used right now");
    });
  }

  @Test
  void adminVoucherNeverLooksAnythingUp() {
    AddOnVoucher v = voucher("90");
    v.setBrokerId(null);
    gate.requireSellable(v, "shop1");
    verifyNoInteractions(brokerDirectory, brokerRulesApi, planRepository, linkRepository, transactions);
  }

  @Test
  void approvedBrokerWithinRightsPasses() {
    assertThatCode(() -> gate.requireSellable(voucher("20"), "shop1")).doesNotThrowAnyException();
  }

  @Test
  void suspendedMissingOrPendingBrokerIsBlocked() {
    status(BrokerStatus.SUSPENDED);
    assertBlocked(voucher("10"));
    status(BrokerStatus.PENDING);
    assertBlocked(voucher("10"));
    when(brokerDirectory.find("b1")).thenReturn(Optional.empty());
    assertBlocked(voucher("10"));
  }

  @Test
  void aParentNarrowingTheMaxAfterCreationBlocksCheckout() {
    rights(new SellRight("STARTER", new BigDecimal("50.00")));
    assertBlocked(voucher("20"));
    assertThatCode(() -> gate.requireSellable(voucher("10"), "shop1")).doesNotThrowAnyException();
  }

  @Test
  void aPlanRemovedFromRightsBlocksCheckout() {
    rights();
    assertBlocked(voucher("1"));
  }

  @Test
  void theMessageNeverNamesTheBroker() {
    status(BrokerStatus.SUSPENDED);
    assertThatThrownBy(() -> gate.requireSellable(voucher("10"), "shop1"))
        .hasMessageNotContaining("Secret Name").hasMessageNotContaining("b1");
  }

  @Test
  void aShopLinkedToAnotherBrokerCannotUseThisBrokersVoucher() {
    when(linkRepository.findByShopId("shop1")).thenReturn(Optional.of(BrokerShopLink.builder().shopId("shop1").brokerId("b2").build()));
    assertBlocked(voucher("10"));
  }

  @Test
  void aShopAlreadyLinkedToTheSameBrokerIsBlockedToo() {
    when(linkRepository.findByShopId("shop1")).thenReturn(Optional.of(BrokerShopLink.builder().shopId("shop1").brokerId("b1").build()));
    assertBlocked(voucher("10"));
  }

  @Test
  void aShopThatEverPaidForAPlanIsBlocked() {
    when(transactions.existsByShopIdAndAmountGreaterThan("shop1", BigDecimal.ZERO)).thenReturn(true);
    assertBlocked(voucher("10"));
  }

  @Test
  void aShopWithNoLinkMayUseAnyApprovedBrokersVoucher() {
    when(linkRepository.findByShopId("shop1")).thenReturn(Optional.empty());
    assertThatCode(() -> gate.requireSellable(voucher("10"), "shop1")).doesNotThrowAnyException();
  }

  @Test
  void aBrokersVoucherForAnHrPlanIsBlocked() {
    Plan hr = new Plan();
    hr.setCode("STARTER");
    hr.setVerticalId("hr");
    hr.setPrice(new BigDecimal("7000.00"));
    hr.setBasePrice(new BigDecimal("5000.00"));
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(hr));
    assertBlocked(voucher("10"));
  }

  @Test
  void aVoucherWithABrokerCutIsNotABrokersVoucher() {
    AddOnVoucher v = voucher("90");
    v.setBrokerId(null);
    v.setCutBrokerId("b1");
    gate.requireSellable(v, "shop1");
    verifyNoInteractions(brokerDirectory, linkRepository, transactions);
  }
}
