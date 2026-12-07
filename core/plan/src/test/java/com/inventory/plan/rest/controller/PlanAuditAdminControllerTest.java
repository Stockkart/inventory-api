package com.inventory.plan.rest.controller;

import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.inventory.plan.rest.dto.response.AuditShopDetailResponse;
import com.inventory.plan.rest.dto.response.AuditShopRow;
import com.inventory.plan.rest.dto.response.AuditShopsPageResponse;
import com.inventory.plan.rest.dto.response.AuditShopsSummary;
import com.inventory.plan.rest.dto.response.AuditTransactionRow;
import com.inventory.plan.rest.dto.response.AuditTransactionTotals;
import com.inventory.plan.rest.dto.response.AuditTransactionsPageResponse;
import com.inventory.plan.rest.dto.response.AuditWalletPageResponse;
import com.inventory.plan.rest.dto.response.AuditWalletRow;
import com.inventory.plan.rest.dto.response.PlanMisResponse;
import com.inventory.plan.service.audit.AuditKind;
import com.inventory.plan.service.audit.WalletAuditService;
import com.inventory.plan.service.audit.ShopAuditService;
import com.inventory.plan.service.audit.TransactionAuditService;
import com.inventory.plan.service.audit.ShopDisplayStatus;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class PlanAuditAdminControllerTest {

  @Mock
  private ShopAuditService service;

  @Mock
  private TransactionAuditService transactionService;

  @Mock
  private WalletAuditService walletService;

  @InjectMocks
  private PlanAuditAdminController controller;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    mvc = MockMvcBuilders.standaloneSetup(controller)
        .setMessageConverters(new ByteArrayHttpMessageConverter(), new MappingJackson2HttpMessageConverter(mapper))
        .build();
  }

  @Test
  void shopsReturnsJsonPage() throws Exception {
    when(service.list(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(AuditShopsPageResponse.builder()
        .entries(List.of(AuditShopRow.builder().shopId("s1").status(ShopDisplayStatus.TRIAL).build()))
        .page(0).size(25).totalItems(1).totalPages(1).summary(AuditShopsSummary.builder().total(1).build())
        .build());

    mvc.perform(get("/api/v1/admin/audit/shops").accept("application/json"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.entries[0].shopId").value("s1"))
        .andExpect(jsonPath("$.data.entries[0].status").value("TRIAL"))
        .andExpect(jsonPath("$.data.totalItems").value(1))
        .andExpect(jsonPath("$.data.summary.total").value(1));
  }

  @Test
  void exportReturnsCsvNotTheShopsRoute() throws Exception {
    when(service.csv(any(), any(), any(), any(), any(), any(), any())).thenReturn("a,b\r\n".getBytes(StandardCharsets.UTF_8));

    mvc.perform(get("/api/v1/admin/audit/shops/export").accept("text/csv"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", startsWith("text/csv")))
        .andExpect(header().string("Content-Disposition", "attachment"))
        .andExpect(content().string("a,b\r\n"));
  }

  @Test
  void shopIdRouteReturnsDetailAndExportStaysCsv() throws Exception {
    when(service.detail("s1")).thenReturn(AuditShopDetailResponse.builder()
        .shop(AuditShopRow.builder().shopId("s1").build()).subscriptionHistory(List.of()).build());
    when(service.csv(any(), any(), any(), any(), any(), any(), any())).thenReturn("a\r\n".getBytes(StandardCharsets.UTF_8));

    mvc.perform(get("/api/v1/admin/audit/shops/s1").accept("application/json"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.shop.shopId").value("s1"));
    mvc.perform(get("/api/v1/admin/audit/shops/export").accept("text/csv"))
        .andExpect(status().isOk())
        .andExpect(content().string("a\r\n"));
  }

  @Test
  void transactionsPassRawParametersToTheService() throws Exception {
    when(transactionService.list(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(AuditTransactionsPageResponse.builder()
            .entries(List.of(AuditTransactionRow.builder().orderId("o1").kind(AuditKind.PLAN)
                .amount(new BigDecimal("1180")).build()))
            .page(0).size(25).totalItems(1).totalPages(1)
            .totals(AuditTransactionTotals.builder().count(1).charged(new BigDecimal("1180")).dateBy("paid").build())
            .build());

    mvc.perform(get("/api/v1/admin/audit/transactions").param("dateBy", "paid").param("from", "2026-11-01")
            .param("to", "2026-11-30").param("status", "REFUNDED").param("refunded", "true")
            .param("shopId", "s1").param("kind", "PLAN").param("q", "SKR").param("page", "2").param("size", "50")
            .accept("application/json"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.entries[0].orderId").value("o1"))
        .andExpect(jsonPath("$.data.entries[0].kind").value("PLAN"))
        .andExpect(jsonPath("$.data.totals.count").value(1))
        .andExpect(jsonPath("$.data.totals.dateBy").value("paid"));
    verify(transactionService).list("paid", LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"),
        "REFUNDED", true, "s1", "PLAN", "SKR", 2, 50);
  }

  @Test
  void transactionsExportReturnsCsv() throws Exception {
    when(transactionService.csv(any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn("a,b\r\n".getBytes(StandardCharsets.UTF_8));

    mvc.perform(get("/api/v1/admin/audit/transactions/export").param("shopId", "s1").accept("text/csv"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", startsWith("text/csv")))
        .andExpect(header().string("Content-Disposition", "attachment"))
        .andExpect(content().string("a,b\r\n"));
    verify(transactionService).csv(eq(null), eq(null), eq(null), eq(null), eq(null), eq("s1"), eq(null), eq(null));
  }

  @Test
  void walletPassesRawParametersToTheService() throws Exception {
    when(walletService.list(any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(AuditWalletPageResponse.builder()
            .entries(List.of(AuditWalletRow.builder().entryId("e1").linkedOrderId("o1").build()))
            .page(0).size(25).totalItems(1).totalPages(1)
            .totals(PlanMisResponse.Wallet.builder().spentOnOrders(new BigDecimal("30")).build())
            .build());

    mvc.perform(get("/api/v1/admin/audit/wallet").param("from", "2026-11-01").param("to", "2026-11-30")
            .param("shopId", "s1").param("source", "ORDER_REDEMPTION").param("q", "o1").param("page", "1")
            .param("size", "10").accept("application/json"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.entries[0].entryId").value("e1"))
        .andExpect(jsonPath("$.data.entries[0].linkedOrderId").value("o1"))
        .andExpect(jsonPath("$.data.totals.spentOnOrders").value(30));
    verify(walletService).list(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"), "s1",
        "ORDER_REDEMPTION", "o1", 1, 10);
  }

  @Test
  void walletExportReturnsCsv() throws Exception {
    when(walletService.csv(any(), any(), any(), any(), any()))
        .thenReturn("a,b\r\n".getBytes(StandardCharsets.UTF_8));

    mvc.perform(get("/api/v1/admin/audit/wallet/export").param("shopId", "s1").accept("text/csv"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", startsWith("text/csv")))
        .andExpect(header().string("Content-Disposition", "attachment"))
        .andExpect(content().string("a,b\r\n"));
    verify(walletService).csv(eq(null), eq(null), eq("s1"), eq(null), eq(null));
  }
}
