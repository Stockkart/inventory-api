package com.inventory.plan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.OrderResult;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.mapper.PlanTransactionMapper;
import com.inventory.plan.mapper.PlanTransactionMapperImpl;
import com.inventory.plan.rest.dto.response.PlanOrderResultResponse;
import com.inventory.plan.service.receipt.PlanOrderGst;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.validation.PlanValidator;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class PlanOrderResultServiceTest {

  private static final String SHOP = "shop-1";
  private static final String ORDER = "order-1";
  private static final Instant PAID_AT = Instant.parse("2026-12-03T07:28:00Z");
  private static final Instant TERM_END = Instant.parse("2027-12-03T00:00:00Z");

  @Mock private PlanPaymentOrderRepository orderRepository;
  @Mock private PlanTransactionRepository transactionRepository;
  @Spy private PlanValidator planValidator = new PlanValidator();
  @Spy private PlanTransactionMapper planTransactionMapper = new PlanTransactionMapperImpl();

  @InjectMocks private PlanOrderResultService service;

  @BeforeEach
  void defaultGstRate() {
    gstRate(new BigDecimal("18"));
  }

  private void gstRate(BigDecimal ratePercent) {
    ReflectionTestUtils.setField(service, "orderGst", new PlanOrderGst(ratePercent));
  }

  private static PlanPaymentOrder order(String status) {
    PlanPaymentOrder o = new PlanPaymentOrder();
    o.setId(ORDER);
    o.setShopId(SHOP);
    o.setPlanId("plan-pro");
    o.setPlanName("Pro");
    o.setStatus(status);
    o.setProvider(PlanPaymentConstants.PROVIDER_RAZORPAY);
    o.setAmount(new BigDecimal("4899.00"));
    o.setCurrency("INR");
    o.setDurationMonths(12);
    o.setSubtotal(new BigDecimal("5498.00"));
    o.setDiscountTotal(new BigDecimal("500.00"));
    o.setWalletCredit(new BigDecimal("99.00"));
    o.setItems(List.of(
        OrderLine.builder().type("PLAN").code("PRO").name("Pro").quantity(1)
            .unitPrice(new BigDecimal("4999.00")).discount(new BigDecimal("500.00"))
            .lineTotal(new BigDecimal("4499.00")).itemSource("VOUCHER").voucherCode("WINTER26").build(),
        OrderLine.builder().type("ADDON").code("WA_1000").name("WhatsApp 1000 msgs").quantity(1)
            .unitPrice(new BigDecimal("499.00")).discount(BigDecimal.ZERO)
            .lineTotal(new BigDecimal("499.00")).itemSource("MANUAL").build()));
    o.setCreatedAt(PAID_AT.minusSeconds(60));
    return o;
  }

  private void given(PlanPaymentOrder order) {
    when(orderRepository.findByIdAndShopId(ORDER, SHOP)).thenReturn(Optional.of(order));
  }

  private static PlanTransaction grant(Instant termEndsAt) {
    PlanTransaction tx = new PlanTransaction();
    tx.setPaymentOrderId(ORDER);
    tx.setTermEndsAt(termEndsAt);
    return tx;
  }

  @Test
  void fulfilledPlanOrderIsSuccessWithTransactionAndValidTill() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setProviderPaymentId("pay_ABC");
    order.setPaymentMethod("upi");
    order.setPaidAt(PAID_AT);
    given(order);
    when(transactionRepository.findFirstByPaymentOrderId(ORDER)).thenReturn(Optional.of(grant(TERM_END)));

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getResult()).isEqualTo(OrderResult.SUCCESS);
    assertThat(result.getTransactionId()).isEqualTo("pay_ABC");
    assertThat(result.getPaidAt()).isEqualTo(PAID_AT);
    assertThat(result.getValidTill()).isEqualTo(TERM_END);
    assertThat(result.isPolling()).isFalse();
    assertThat(result.getRetryPlanId()).isNull();
    assertThat(result.getAmount()).isEqualByComparingTo("4899.00");
    assertThat(result.getItems()).hasSize(2);
    assertThat(result.getItems().get(0).getName()).isEqualTo("Pro");
    assertThat(result.getItems().get(0).getQuantity()).isEqualTo(1);
    assertThat(result.getItems().get(0).getLineTotal()).isEqualByComparingTo("4499.00");
  }

  @Test
  void addOnOnlyValidTillIsOrderTermEnd() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setAddOnOnly(true);
    order.setTermEndsAt(TERM_END);
    given(order);
    when(transactionRepository.findFirstByPaymentOrderId(ORDER)).thenReturn(Optional.empty());

    assertThat(service.getResult(SHOP, ORDER).getValidTill()).isEqualTo(TERM_END);
  }

  @Test
  void walletOrderHasNoTransactionId() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setProvider(PlanPaymentConstants.PROVIDER_WALLET);
    given(order);

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getProvider()).isEqualTo("wallet");
    assertThat(result.getTransactionId()).isNull();
  }

  @Test
  void paidOrderIsProcessingAndPolls() {
    given(order(PlanPaymentConstants.STATUS_PAID));

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getResult()).isEqualTo(OrderResult.PROCESSING);
    assertThat(result.isPolling()).isTrue();
    assertThat(result.getMessage()).isEqualTo(PlanPaymentConstants.RESULT_MESSAGE_PROCESSING);
    assertThat(result.getValidTill()).isNull();
  }

  @Test
  void fulfilmentFailedHasSupportMessage() {
    given(order(PlanPaymentConstants.STATUS_FULFILMENT_FAILED));

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getResult()).isEqualTo(OrderResult.PROCESSING);
    assertThat(result.isPolling()).isFalse();
    assertThat(result.getMessage()).isEqualTo(PlanPaymentConstants.RESULT_MESSAGE_NEEDS_SUPPORT)
        .contains("Contact support");
  }

  @Test
  void pendingOrderPolls() {
    given(order(PlanPaymentConstants.STATUS_PAYMENT_PENDING));

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getResult()).isEqualTo(OrderResult.PENDING);
    assertThat(result.isPolling()).isTrue();
    assertThat(result.getMessage()).isEqualTo(PlanPaymentConstants.RESULT_MESSAGE_PENDING);
  }

  @Test
  void expiredPlanOrderOffersRetryPlanId() {
    given(order(PlanPaymentConstants.STATUS_EXPIRED));

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getResult()).isEqualTo(OrderResult.EXPIRED);
    assertThat(result.getRetryPlanId()).isEqualTo("plan-pro");
    assertThat(result.getMessage()).isEqualTo(PlanPaymentConstants.RESULT_MESSAGE_EXPIRED);
  }

  @Test
  void expiredAddOnOnlyOrderHasNoRetryPlanId() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_CANCELLED);
    order.setAddOnOnly(true);
    given(order);

    assertThat(service.getResult(SHOP, ORDER).getRetryPlanId()).isNull();
  }

  @Test
  void refundedCarriesAmountNotReason() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_REFUNDED);
    order.setRefundedAmount(new BigDecimal("4899.00"));
    order.setRefundedAt(PAID_AT.plusSeconds(3600));
    order.setRefundReason("internal: duplicate test order");
    given(order);

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getResult()).isEqualTo(OrderResult.REFUNDED);
    assertThat(result.getRefundedAmount()).isEqualByComparingTo("4899.00");
    assertThat(result.getMessage()).isEqualTo(PlanPaymentConstants.RESULT_MESSAGE_REFUNDED);
    assertThat(result.getRetryPlanId()).isNull();
    assertThat(Arrays.stream(PlanOrderResultResponse.class.getDeclaredFields()).map(f -> f.getName()))
        .doesNotContain("refundReason", "failureReason");
  }

  @Test
  void failedNeverLeaksFailureReason() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_PAYMENT_FAILED);
    order.setFailureReason("Gateway order could not be created: boom");
    given(order);

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getResult()).isEqualTo(OrderResult.FAILED);
    assertThat(result.getMessage()).isEqualTo(PlanPaymentConstants.RESULT_MESSAGE_FAILED).doesNotContain("boom");
    assertThat(result.getRetryPlanId()).isEqualTo("plan-pro");
  }

  @Test
  void gstSplitHiddenWhenGstRateIsZero() {
    given(orderWithStoredSplit());
    gstRate(BigDecimal.ZERO);

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getTaxableAmount()).isNull();
    assertThat(result.getGstAmount()).isNull();
    assertThat(result.getGstRatePercent()).isNull();
  }

  @Test
  void gstSplitHiddenWhenGstRateIsUnset() {
    given(orderWithStoredSplit());
    gstRate(null);

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getGstAmount()).isNull();
  }

  @Test
  void gstSplitShownWhenGstRateIsAboveZero() {
    given(orderWithStoredSplit());
    gstRate(new BigDecimal("18"));

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getTaxableAmount()).isEqualByComparingTo("4151.69");
    assertThat(result.getGstAmount()).isEqualByComparingTo("747.31");
    assertThat(result.getGstRatePercent()).isEqualByComparingTo("18");
  }

  @Test
  void gstSplitFallbackForOldOrder() {
    given(order(PlanPaymentConstants.STATUS_FULFILLED));
    gstRate(new BigDecimal("18"));

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getTaxableAmount()).isEqualByComparingTo("4151.69");
    assertThat(result.getGstAmount()).isEqualByComparingTo("747.31");
    assertThat(result.getGstRatePercent()).isEqualByComparingTo("18");
  }

  private PlanPaymentOrder orderWithStoredSplit() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setTaxableAmount(new BigDecimal("4151.69"));
    order.setGstAmount(new BigDecimal("747.31"));
    order.setGstRatePercent(new BigDecimal("18"));
    return order;
  }

  @Test
  void aFullyWalletPaidOrderHasNoGstRows() {
    PlanPaymentOrder order = orderWithStoredSplit();
    order.setAmount(BigDecimal.ZERO);
    order.setTaxableAmount(BigDecimal.ZERO);
    order.setGstAmount(BigDecimal.ZERO);
    given(order);

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.getGstAmount()).isNull();
    assertThat(result.getTaxableAmount()).isNull();
  }

  @Test
  void paidOrdersOfEveryPaidStatusReportAReceipt() {
    for (String status : List.of(PlanPaymentConstants.STATUS_PAID, PlanPaymentConstants.STATUS_FULFILLED,
        PlanPaymentConstants.STATUS_FULFILMENT_FAILED, PlanPaymentConstants.STATUS_REFUNDED)) {
      PlanPaymentOrder order = order(status);
      order.setReceiptNumber("SKR/2026-27/000123");
      given(order);

      PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

      assertThat(result.isReceiptAvailable()).as(status).isTrue();
      assertThat(result.getReceiptNumber()).as(status).isEqualTo("SKR/2026-27/000123");
    }
  }

  @Test
  void unpaidOrdersHaveNoReceipt() {
    for (String status : List.of(PlanPaymentConstants.STATUS_CREATED, PlanPaymentConstants.STATUS_PAYMENT_PENDING,
        PlanPaymentConstants.STATUS_PAYMENT_FAILED, PlanPaymentConstants.STATUS_EXPIRED)) {
      given(order(status));

      PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

      assertThat(result.isReceiptAvailable()).as(status).isFalse();
      assertThat(result.getReceiptNumber()).as(status).isNull();
    }
  }

  @Test
  void aPaidOrderNotYetNumberedStillOffersTheReceipt() {
    given(order(PlanPaymentConstants.STATUS_PAID));

    PlanOrderResultResponse result = service.getResult(SHOP, ORDER);

    assertThat(result.isReceiptAvailable()).isTrue();
    assertThat(result.getReceiptNumber()).isNull();
  }

  @Test
  void getResultOfOtherShopIs404() {
    when(orderRepository.findByIdAndShopId(ORDER, "shop-2")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.getResult("shop-2", ORDER)).isInstanceOf(ResourceNotFoundException.class);
  }
}
