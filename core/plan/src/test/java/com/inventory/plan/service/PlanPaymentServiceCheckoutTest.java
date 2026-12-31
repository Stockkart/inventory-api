package com.inventory.plan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditService;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.OrderPhase;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PricedCart;
import com.inventory.plan.domain.model.TermsAcceptance;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.mapper.PlanMapper;
import com.inventory.plan.payment.PaymentGatewayPort;
import com.inventory.plan.payment.PaymentGatewayResolver;
import com.inventory.plan.payment.dto.CreateCheckoutResult;
import com.inventory.plan.rest.dto.request.CreatePlanCheckoutRequest;
import com.inventory.plan.rest.dto.request.QuoteRequest;
import com.inventory.plan.rest.dto.response.PlanCheckoutResponse;
import com.inventory.plan.service.order.OrderFulfilmentService;
import com.inventory.plan.service.order.OrderReservations;
import com.inventory.plan.service.order.PaymentOrderStateService;
import com.inventory.plan.utils.CheckoutRequestHash;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.utils.constants.PricingConstants;
import com.inventory.plan.validation.PlanValidator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PlanPaymentServiceCheckoutTest {

  private static final Instant NOW = Instant.parse("2026-09-01T10:00:00Z");
  private static final Instant TERM_END = Instant.parse("2027-03-01T00:00:00Z");

  @Mock private PlanRepository planRepository;
  @Mock private PlanPaymentOrderRepository orderRepository;
  @Mock private PlanMapper planMapper;
  @Mock private PlanValidator planValidator;
  @Mock private PaymentGatewayResolver gatewayResolver;
  @Mock private PaymentGatewayPort gateway;
  @Mock private MetricsWrapper metrics;
  @Mock private OrderPricingService pricing;
  @Mock private PaymentOrderStateService stateService;
  @Mock private OrderReservations reservations;
  @Mock private OrderFulfilmentService fulfilmentService;
  @Mock private PlanService planService;
  @Mock private AuditService auditService;

  @InjectMocks
  private PlanPaymentService service;

  private final Plan plan = plan();

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    service.termsVersion = "2026-12-08";
    when(planRepository.findByCode("GROWTH")).thenReturn(Optional.of(plan));
    when(pricing.price(eq(plan), any(), eq("shop-1"))).thenReturn(cart());
    when(gatewayResolver.resolve()).thenReturn(gateway);
    when(gatewayResolver.activePublicKey()).thenReturn("rzp_key");
    when(gateway.providerId()).thenReturn(PlanPaymentConstants.PROVIDER_RAZORPAY);
    when(gateway.createCheckout(any())).thenReturn(CreateCheckoutResult.builder().providerOrderId("rzp_1").build());
    when(orderRepository.insert(any(PlanPaymentOrder.class))).thenAnswer(inv -> {
      PlanPaymentOrder order = inv.getArgument(0);
      order.setId("order-1");
      return order;
    });
    when(stateService.attachProviderOrder(eq("order-1"), eq("rzp_1"), any())).thenAnswer(inv -> {
      PlanPaymentOrder order = pending();
      return Optional.of(order);
    });
  }

  @Test
  void createsReservesAndOpensTheOrder() {
    PlanCheckoutResponse response = service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7");

    ArgumentCaptor<PlanPaymentOrder> inserted = ArgumentCaptor.forClass(PlanPaymentOrder.class);
    verify(orderRepository).insert(inserted.capture());
    PlanPaymentOrder order = inserted.getValue();
    assertThat(order.getStatus()).isEqualTo(PlanPaymentConstants.STATUS_CREATED);
    assertThat(order.getIdempotencyKey()).isEqualTo("key-1");
    assertThat(order.getRequestHash()).isEqualTo(hash());
    assertThat(order.getExpiresAt()).isEqualTo(NOW.plusSeconds(30 * 60));
    assertThat(order.getAmount()).isEqualByComparingTo("9999");
    // the price includes 18% GST; the split is stored on the order and adds up exactly
    assertThat(order.getTaxableAmount()).isEqualByComparingTo("8473.73");
    assertThat(order.getGstAmount()).isEqualByComparingTo("1525.27");
    assertThat(order.getGstRatePercent()).isEqualByComparingTo("18");
    verify(reservations).reserve(eq(order), any());
    assertThat(response.getStatus()).isEqualTo(PlanPaymentConstants.STATUS_PAYMENT_PENDING);
    assertThat(response.getRazorpay().getOrderId()).isEqualTo("rzp_1");
    assertThat(response.getRazorpay().getKeyId()).isEqualTo("rzp_key");
  }

  @Test
  void repeatedKeyWithTheSameCartReturnsTheSameOrder() {
    when(orderRepository.findByShopIdAndIdempotencyKey("shop-1", "key-1")).thenReturn(Optional.of(pending()));

    PlanCheckoutResponse response = service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7");

    assertThat(response.getOrderId()).isEqualTo("order-1");
    verify(orderRepository, never()).insert(any(PlanPaymentOrder.class));
    verify(gateway, never()).createCheckout(any());
  }

  @Test
  void repeatedKeyWithADifferentCartIsRejected() {
    PlanPaymentOrder other = pending();
    other.setRequestHash("different");
    when(orderRepository.findByShopIdAndIdempotencyKey("shop-1", "key-1")).thenReturn(Optional.of(other));

    assertThatThrownBy(() -> service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7"))
        .isInstanceOfSatisfying(BaseException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED));
  }

  @Test
  void repeatedKeyOfAnEndedCheckoutAsksForANewOne() {
    PlanPaymentOrder expired = pending();
    expired.setStatus(PlanPaymentConstants.STATUS_EXPIRED);
    when(orderRepository.findByShopIdAndIdempotencyKey("shop-1", "key-1")).thenReturn(Optional.of(expired));

    assertThatThrownBy(() -> service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7"))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void parallelInsertWithTheSameKeyReplaysTheWinner() {
    when(orderRepository.findByShopIdAndIdempotencyKey("shop-1", "key-1"))
        .thenReturn(Optional.empty(), Optional.of(pending()));
    when(orderRepository.insert(any(PlanPaymentOrder.class))).thenThrow(new DuplicateKeyException("dup"));

    assertThat(service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7").getOrderId()).isEqualTo("order-1");
    verify(reservations, never()).reserve(any(), any());
  }

  @Test
  void failedReservationCancelsTheOrder() {
    Mockito.doThrow(new ValidationException("Voucher sold out")).when(reservations).reserve(any(), any());

    assertThatThrownBy(() -> service.createCheckout("shop-1", request(), null, "user-1", "203.0.113.7")).isInstanceOf(ValidationException.class);

    verify(stateService).endUnpaid(eq("order-1"), eq(PlanPaymentConstants.STATUS_CANCELLED), anyString(), any());
    verify(gateway, never()).createCheckout(any());
  }

  @Test
  void gatewayFailureEndsTheOrderAndReleasesReservations() {
    when(gateway.createCheckout(any())).thenThrow(new IllegalStateException("razorpay down"));
    when(stateService.endUnpaid(eq("order-1"), eq(PlanPaymentConstants.STATUS_PAYMENT_FAILED), anyString(), any()))
        .thenReturn(true);

    assertThatThrownBy(() -> service.createCheckout("shop-1", request(), null, "user-1", "203.0.113.7")).isInstanceOf(IllegalStateException.class);

    verify(reservations).releaseEnded(any(), any());
  }

  @Test
  void withoutAKeyAnOpenOrderForTheSameCartIsReturned() {
    when(orderRepository.findFirstByShopIdAndRequestHashAndStatusInAndExpiresAtAfterOrderByCreatedAtDesc(
        eq("shop-1"), eq(hash()), eq(PlanPaymentConstants.OPEN_STATUSES), eq(NOW))).thenReturn(Optional.of(pending()));

    PlanCheckoutResponse response = service.createCheckout("shop-1", request(), null, "user-1", "203.0.113.7");

    assertThat(response.getOrderId()).isEqualTo("order-1");
    assertThat(response.getPhase()).isEqualTo(OrderPhase.AWAITING_PAYMENT);
    verify(orderRepository, never()).insert(any(PlanPaymentOrder.class));
    verify(gateway, never()).createCheckout(any());
  }

  @Test
  void aPlanChangeWhilePaidDaysRemainIsRefusedBeforeAnyOrder() {
    Mockito.doThrow(new BaseException(ErrorCode.PLAN_CHANGE_NOT_ALLOWED, "no"))
        .when(planService).requirePlanChangeAllowed("shop-1", plan);

    assertThatThrownBy(() -> service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7"))
        .isInstanceOfSatisfying(BaseException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PLAN_CHANGE_NOT_ALLOWED));
    verify(orderRepository, never()).insert(any(PlanPaymentOrder.class));
  }

  @Test
  void anOrderTheWalletPaysInFullSkipsTheGatewayAndFulfils() {
    OrderLine line = OrderLine.builder().type("PLAN").code("GROWTH").quantity(1).unitPrice(new BigDecimal("9999"))
        .discount(BigDecimal.ZERO).lineTotal(new BigDecimal("9999")).walletCredit(new BigDecimal("9999")).build();
    when(pricing.price(eq(plan), any(), eq("shop-1"))).thenReturn(new PricedCart(plan, List.of(line),
        new BigDecimal("9999"), BigDecimal.ZERO, new BigDecimal("9999"), BigDecimal.ZERO, 12));
    PlanPaymentOrder fulfilled = pending();
    fulfilled.setProvider(PlanPaymentConstants.PROVIDER_WALLET);
    fulfilled.setStatus(PlanPaymentConstants.STATUS_FULFILLED);
    when(fulfilmentService.fulfil("order-1")).thenReturn(fulfilled);

    PlanCheckoutResponse response = service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7");

    ArgumentCaptor<PlanPaymentOrder> inserted = ArgumentCaptor.forClass(PlanPaymentOrder.class);
    verify(orderRepository).insert(inserted.capture());
    assertThat(inserted.getValue().getProvider()).isEqualTo(PlanPaymentConstants.PROVIDER_WALLET);
    verify(reservations).reserve(any(), any());
    verify(stateService).markPaid(eq("order-1"), eq(null), eq(PlanPaymentConstants.PAYMENT_METHOD_WALLET), any());
    verify(gateway, never()).createCheckout(any());
    assertThat(response.getStatus()).isEqualTo(PlanPaymentConstants.STATUS_FULFILLED);
    assertThat(response.getRazorpay()).isNull();
  }

  @Test
  void anAddOnOnlyCartIsPricedAgainstTheCurrentPlanAndMarkedOnTheOrder() {
    OrderLine line = OrderLine.builder().type("OCR_TOPUP").code("OCR_TOPUP_500").quantity(1)
        .unitPrice(new BigDecimal("199")).discount(BigDecimal.ZERO).lineTotal(new BigDecimal("199")).build();
    when(pricing.priceAddOnOnly(eq("shop-1"), any())).thenReturn(new PricedCart(plan, List.of(line),
        new BigDecimal("199"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("199"), 0, true, TERM_END));
    PlanPaymentOrder opened = pending();
    opened.setAddOnOnly(true);
    opened.setTermEndsAt(TERM_END);
    when(stateService.attachProviderOrder(eq("order-1"), eq("rzp_1"), any())).thenReturn(Optional.of(opened));
    CreatePlanCheckoutRequest request = addOnOnlyRequest();
    request.setDurationMonths(24);

    PlanCheckoutResponse response = service.createCheckout("shop-1", request, "key-2", "user-1", "203.0.113.7");

    ArgumentCaptor<PlanPaymentOrder> inserted = ArgumentCaptor.forClass(PlanPaymentOrder.class);
    verify(orderRepository).insert(inserted.capture());
    PlanPaymentOrder order = inserted.getValue();
    assertThat(order.isAddOnOnly()).isTrue();
    assertThat(order.getPlanId()).isEqualTo("plan-1");
    assertThat(order.getPlanCode()).isEqualTo("GROWTH");
    assertThat(order.getDurationMonths()).isNull();
    assertThat(order.getTermEndsAt()).isEqualTo(TERM_END);
    assertThat(order.getAmount()).isEqualByComparingTo("199");
    assertThat(order.getRequestHash()).isEqualTo(CheckoutRequestHash.of("shop-1",
        PricingConstants.ADD_ON_ONLY_CART_KEY, addOnOnlyRequest()));
    verify(pricing, never()).price(any(), any(), anyString());
    verify(planRepository, never()).findByCode(anyString());
    assertThat(response.isAddOnOnly()).isTrue();
    assertThat(response.getTermEndsAt()).isEqualTo(TERM_END);
  }

  @Test
  void aPlanCartIsNotAddOnOnly() {
    service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7");

    ArgumentCaptor<PlanPaymentOrder> inserted = ArgumentCaptor.forClass(PlanPaymentOrder.class);
    verify(orderRepository).insert(inserted.capture());
    assertThat(inserted.getValue().isAddOnOnly()).isFalse();
    assertThat(inserted.getValue().getDurationMonths()).isEqualTo(12);
    assertThat(inserted.getValue().getTermEndsAt()).isNull();
  }

  @Test
  void anAddOnOnlyRetryReplaysWithoutRepricing() {
    PlanPaymentOrder existing = pending();
    existing.setAddOnOnly(true);
    existing.setRequestHash(CheckoutRequestHash.of("shop-1", PricingConstants.ADD_ON_ONLY_CART_KEY, addOnOnlyRequest()));
    when(orderRepository.findByShopIdAndIdempotencyKey("shop-1", "key-2")).thenReturn(Optional.of(existing));

    PlanCheckoutResponse response = service.createCheckout("shop-1", addOnOnlyRequest(), "key-2", "user-1", "203.0.113.7");

    assertThat(response.getOrderId()).isEqualTo("order-1");
    assertThat(response.isAddOnOnly()).isTrue();
    verify(pricing, never()).priceAddOnOnly(anyString(), any());
  }

  @Test
  void theOrderStoresTheYearsItWasPricedForAndAReplayShowsThem() {
    OrderLine staff = OrderLine.builder().type("ADDON").code("HR_STAFF").quantity(1).years(2)
        .unitPrice(new BigDecimal("150")).discount(BigDecimal.ZERO).lineTotal(new BigDecimal("300")).build();
    when(pricing.priceAddOnOnly(eq("shop-1"), any())).thenReturn(new PricedCart(plan, List.of(staff),
        new BigDecimal("300"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("300"), 0, true, TERM_END));

    service.createCheckout("shop-1", addOnOnlyRequest(), "key-2", "user-1", "203.0.113.7");

    ArgumentCaptor<PlanPaymentOrder> inserted = ArgumentCaptor.forClass(PlanPaymentOrder.class);
    verify(orderRepository).insert(inserted.capture());
    PlanPaymentOrder order = inserted.getValue();
    assertThat(order.getAmount()).isEqualByComparingTo("300");
    assertThat(order.getItems()).containsExactly(staff);

    // the same key after another year was paid: the stored order answers, nothing is priced again
    order.setStatus(PlanPaymentConstants.STATUS_PAYMENT_PENDING);
    order.setProviderOrderId("rzp_1");
    when(orderRepository.findByShopIdAndIdempotencyKey("shop-1", "key-2")).thenReturn(Optional.of(order));
    PlanCheckoutResponse replay =
        service.createCheckout("shop-1", addOnOnlyRequest(), "key-2", "user-1", "203.0.113.7");

    assertThat(replay.getItems()).singleElement().satisfies(item -> {
      assertThat(item.getYears()).isEqualTo(2);
      assertThat(item.getGrossAmount()).isEqualByComparingTo("300");
    });
    verify(pricing, times(1)).priceAddOnOnly(any(), any());
  }

  @Test
  void theOrderRecordsWhoAcceptedTheNoRefundTermsAndWhen() {
    service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7");

    ArgumentCaptor<PlanPaymentOrder> inserted = ArgumentCaptor.forClass(PlanPaymentOrder.class);
    verify(orderRepository).insert(inserted.capture());
    TermsAcceptance acceptance = inserted.getValue().getTermsAcceptance();
    assertThat(acceptance.getUserId()).isEqualTo("user-1");
    assertThat(acceptance.getClientIp()).isEqualTo("203.0.113.7");
    assertThat(acceptance.getTermsVersion()).isEqualTo("2026-12-08");
    assertThat(acceptance.getAcceptedAt()).isEqualTo(NOW);
  }

  @Test
  void anOrderTheWalletPaysInFullAlsoRecordsTheAgreement() {
    OrderLine line = OrderLine.builder().type("PLAN").code("GROWTH").quantity(1).unitPrice(new BigDecimal("9999"))
        .discount(BigDecimal.ZERO).lineTotal(new BigDecimal("9999")).walletCredit(new BigDecimal("9999")).build();
    when(pricing.price(eq(plan), any(), eq("shop-1"))).thenReturn(new PricedCart(plan, List.of(line),
        new BigDecimal("9999"), BigDecimal.ZERO, new BigDecimal("9999"), BigDecimal.ZERO, 12));
    when(fulfilmentService.fulfil("order-1")).thenReturn(pending());

    service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7");

    ArgumentCaptor<PlanPaymentOrder> inserted = ArgumentCaptor.forClass(PlanPaymentOrder.class);
    verify(orderRepository).insert(inserted.capture());
    assertThat(inserted.getValue().getTermsAcceptance().getUserId()).isEqualTo("user-1");
  }

  @Test
  void aRetryWithoutTheAgreementIsRefusedBeforeTheOrderIsLookedUp() {
    doThrow(new ValidationException("Please accept the Terms and Refund Policy to continue."))
        .when(planValidator).validateCreateCheckoutRequest(eq("shop-1"), any(), eq("key-1"));

    assertThatThrownBy(() -> service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7"))
        .isInstanceOf(ValidationException.class);
    verify(orderRepository, never()).findByShopIdAndIdempotencyKey(anyString(), anyString());
    verify(orderRepository, never()).insert(any(PlanPaymentOrder.class));
  }

  /** Pricing refuses a plan of another business type, and it runs before the order is saved. */
  @Test
  void aCartThatPricingRefusesSavesNoOrder() {
    when(pricing.price(eq(plan), any(), eq("shop-1")))
        .thenThrow(new ResourceNotFoundException("Plan", "code", "GROWTH"));

    assertThatThrownBy(() -> service.createCheckout("shop-1", request(), "key-1", "user-1", "203.0.113.7"))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(orderRepository, never()).insert(any(PlanPaymentOrder.class));
  }

  private static CreatePlanCheckoutRequest addOnOnlyRequest() {
    CreatePlanCheckoutRequest request = new CreatePlanCheckoutRequest();
    request.setAddOns(List.of(new QuoteRequest.AddOnLine("OCR_TOPUP_500", 1)));
    return request;
  }

  private String hash() {
    CreatePlanCheckoutRequest request = request();
    request.setDurationMonths(12);
    return CheckoutRequestHash.of("shop-1", "GROWTH", request);
  }

  private static CreatePlanCheckoutRequest request() {
    CreatePlanCheckoutRequest request = new CreatePlanCheckoutRequest();
    request.setPlanCode("GROWTH");
    return request;
  }

  private PlanPaymentOrder pending() {
    PlanPaymentOrder order = new PlanPaymentOrder();
    order.setId("order-1");
    order.setShopId("shop-1");
    order.setStatus(PlanPaymentConstants.STATUS_PAYMENT_PENDING);
    order.setProvider(PlanPaymentConstants.PROVIDER_RAZORPAY);
    order.setProviderOrderId("rzp_1");
    order.setRequestHash(hash());
    return order;
  }

  private PricedCart cart() {
    OrderLine line = OrderLine.builder().type("PLAN").code("GROWTH").quantity(1)
        .unitPrice(new BigDecimal("9999")).discount(BigDecimal.ZERO).lineTotal(new BigDecimal("9999")).build();
    return new PricedCart(plan, List.of(line), new BigDecimal("9999"), BigDecimal.ZERO, BigDecimal.ZERO,
        new BigDecimal("9999"), 12);
  }

  private static Plan plan() {
    Plan plan = new Plan();
    plan.setId("plan-1");
    plan.setCode("GROWTH");
    plan.setPlanName("Growth");
    plan.setActive(true);
    return plan;
  }
}
