package com.inventory.plan.rest.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.inventory.common.exception.AuthenticationException;
import com.inventory.plan.domain.model.OrderPhase;
import com.inventory.plan.domain.model.OrderResult;
import com.inventory.plan.rest.dto.request.QuoteRequest;
import com.inventory.plan.rest.dto.response.PlanOrderResultResponse;
import com.inventory.plan.rest.dto.response.PlanOrderStatusResponse;
import com.inventory.plan.rest.dto.response.PurchaseLineResponse;
import com.inventory.plan.rest.dto.response.QuoteResponse;
import com.inventory.plan.service.OrderPricingService;
import com.inventory.plan.service.PlanOrderResultService;
import com.inventory.plan.service.PlanPaymentService;
import com.inventory.plan.service.receipt.PlanReceipt;
import com.inventory.plan.service.receipt.PlanReceiptService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Pins the JSON field names that platform/contracts QuoteRequest/QuoteResponse mirror. */
@ExtendWith(MockitoExtension.class)
class PlanOrderControllerTest {

  @Mock
  private OrderPricingService orderPricingService;

  @Mock
  private PlanPaymentService planPaymentService;

  @Mock
  private PlanOrderResultService planOrderResultService;

  @Mock
  private PlanReceiptService planReceiptService;

  @InjectMocks
  private PlanOrderController controller;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.standaloneSetup(controller).build();
  }

  @Test
  void quoteContract() throws Exception {
    ArgumentCaptor<QuoteRequest> captor = ArgumentCaptor.forClass(QuoteRequest.class);
    when(orderPricingService.quote(ArgumentMatchers.any(), captor.capture())).thenReturn(QuoteResponse.builder()
        .items(List.of(QuoteResponse.QuoteItem.builder()
            .type("PLAN").code("PROFESSIONAL").name("Professional").quantity(1)
            .unitPrice(new BigDecimal("9999")).discount(BigDecimal.ZERO)
            .lineTotal(new BigDecimal("9999")).itemSource("MANUAL").build()))
        .subtotal(new BigDecimal("9999"))
        .discountTotal(BigDecimal.ZERO)
        .walletCredit(BigDecimal.ZERO)
        .taxInclusive(true)
        .grandTotal(new BigDecimal("9999"))
        .currency("INR")
        .durationMonths(12)
        .pricingVersion(1)
        .quotedAt(Instant.parse("2026-09-27T10:00:00Z"))
        .expiresAt(Instant.parse("2026-09-27T10:15:00Z"))
        .build());

    mvc.perform(post("/api/v1/plans/orders/quote")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"planCode":"PROFESSIONAL","durationMonths":12,
                 "addOns":[],"voucherCodes":[],"applyWalletCredit":true}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.items[0].type").value("PLAN"))
        .andExpect(jsonPath("$.data.items[0].code").value("PROFESSIONAL"))
        .andExpect(jsonPath("$.data.items[0].unitPrice").value(9999))
        .andExpect(jsonPath("$.data.items[0].lineTotal").value(9999))
        .andExpect(jsonPath("$.data.items[0].itemSource").value("MANUAL"))
        .andExpect(jsonPath("$.data.subtotal").value(9999))
        .andExpect(jsonPath("$.data.discountTotal").value(0))
        .andExpect(jsonPath("$.data.walletCredit").value(0))
        .andExpect(jsonPath("$.data.taxInclusive").value(true))
        .andExpect(jsonPath("$.data.grandTotal").value(9999))
        .andExpect(jsonPath("$.data.currency").value("INR"))
        .andExpect(jsonPath("$.data.durationMonths").value(12))
        .andExpect(jsonPath("$.data.pricingVersion").value(1))
        .andExpect(jsonPath("$.data.quotedAt").exists())
        .andExpect(jsonPath("$.data.expiresAt").exists());

    assertThat(captor.getValue().getPlanCode()).isEqualTo("PROFESSIONAL");
    assertThat(captor.getValue().getApplyWalletCredit()).isTrue();
  }

  @Test
  void cancelContract() throws Exception {
    when(planPaymentService.cancelOrder("shop-1", "order-1")).thenReturn(
        PlanOrderStatusResponse.builder()
            .orderId("order-1").status("CANCELLED")
            .phase(OrderPhase.ENDED).build());

    mvc.perform(post("/api/v1/plans/orders/order-1/cancel").requestAttr("shopId", "shop-1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.orderId").value("order-1"))
        .andExpect(jsonPath("$.data.status").value("CANCELLED"))
        .andExpect(jsonPath("$.data.phase").value("ENDED"));
  }

  @Test
  void resultContract() throws Exception {
    when(planOrderResultService.getResult("shop-1", "order-1")).thenReturn(PlanOrderResultResponse.builder()
        .orderId("order-1").status("FULFILLED").phase(OrderPhase.FULFILLED).result(OrderResult.SUCCESS)
        .message("Your payment is complete and your plan is active.").polling(false)
        .provider("razorpay").transactionId("pay_ABC").paidAt(Instant.parse("2026-12-03T07:28:00Z"))
        .planName("Pro").items(List.of(proLine()))
        .amount(new BigDecimal("4999.00")).currency("INR")
        .validTill(Instant.parse("2027-12-03T00:00:00Z")).retryPlanId(null)
        .build());

    mvc.perform(get("/api/v1/plans/orders/order-1").requestAttr("shopId", "shop-1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.orderId").value("order-1"))
        .andExpect(jsonPath("$.data.result").value("SUCCESS"))
        .andExpect(jsonPath("$.data.message").value("Your payment is complete and your plan is active."))
        .andExpect(jsonPath("$.data.polling").value(false))
        .andExpect(jsonPath("$.data.transactionId").value("pay_ABC"))
        .andExpect(jsonPath("$.data.items[0].name").value("Pro"))
        .andExpect(jsonPath("$.data.items[0].lineTotal").value(4999.00))
        .andExpect(jsonPath("$.data.validTill").exists())
        .andExpect(jsonPath("$.data.retryPlanId").doesNotExist());
  }

  private static PurchaseLineResponse proLine() {
    PurchaseLineResponse line = new PurchaseLineResponse();
    line.setType("PLAN");
    line.setCode("PRO");
    line.setName("Pro");
    line.setQuantity(1);
    line.setLineTotal(new BigDecimal("4999.00"));
    return line;
  }

  @Test
  void receiptIsAPdfAttachmentNamedAfterTheReceiptNumberNotTheOrderId() throws Exception {
    byte[] pdf = "%PDF-1.4 receipt".getBytes();
    when(planReceiptService.render("shop-1", "order-1"))
        .thenReturn(new PlanReceipt("SKR/2026-27/000123", pdf));

    mvc.perform(get("/api/v1/plans/orders/order-1/receipt").requestAttr("shopId", "shop-1"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_PDF))
        .andExpect(header().string("Content-Disposition",
            "attachment; filename=\"StockKart-receipt-SKR-2026-27-000123.pdf\""))
        .andExpect(content().bytes(pdf));
  }

  @Test
  void receiptWithoutShopIsUnauthorized() {
    assertThatThrownBy(() -> controller.receipt("order-1", new MockHttpServletRequest()))
        .isInstanceOf(AuthenticationException.class);
  }

  @Test
  void resultWithoutShopIsUnauthorized() {
    assertThatThrownBy(() -> controller.result("order-1", new MockHttpServletRequest()))
        .isInstanceOf(AuthenticationException.class);
  }
}
