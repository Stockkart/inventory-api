package com.inventory.analytics.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.analytics.mapper.CustomerAnalyticsMapper;
import com.inventory.analytics.rest.dto.response.CustomerAnalyticsResponse;
import com.inventory.analytics.utils.AnalyticsSalesQueries;
import com.inventory.analytics.utils.AnalyticsSalesQueries.CustomerTotal;
import com.inventory.analytics.utils.CustomerAnalyticsUtils;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.user.domain.repository.CustomerRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.test.util.ReflectionTestUtils;

/** Customer analytics narrowed to one exact customer reads that customer only. */
class CustomerAnalyticsServiceOneCustomerTest {

  private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
  private static final Instant END = Instant.parse("2026-12-28T00:00:00Z");

  private AnalyticsSalesQueries salesQueries;
  private CustomerAnalyticsService service;

  @BeforeEach
  void setUp() {
    salesQueries = mock(AnalyticsSalesQueries.class);
    CustomerAnalyticsUtils utils = new CustomerAnalyticsUtils();
    ReflectionTestUtils.setField(utils, "customerRepository", mock(CustomerRepository.class));
    service = new CustomerAnalyticsService();
    ReflectionTestUtils.setField(service, "customerUtils", utils);
    ReflectionTestUtils.setField(service, "salesQueries", salesQueries);
    ReflectionTestUtils.setField(service, "customerAnalyticsMapper", Mappers.getMapper(CustomerAnalyticsMapper.class));
    ReflectionTestUtils.setField(service, "metrics", mock(MetricsWrapper.class));
  }

  @Test
  void theAnswerHoldsThatCustomerAndSkipsTheShopWideCounts() {
    when(salesQueries.customerTotals("shop-1", START, END, "c1")).thenReturn(List.of(
        new CustomerTotal("c1", "FAHAD ALI", 4, new BigDecimal("1000"), START, END, 3)));

    CustomerAnalyticsResponse got = service.getCustomerAnalytics("shop-1", START, END, 10, false, " c1 ");

    assertEquals(1, got.getTopCustomers().size());
    assertEquals("FAHAD ALI", got.getTopCustomers().get(0).getCustomerName());
    assertEquals(new BigDecimal("250.00"), got.getTopCustomers().get(0).getAverageOrderValue());
    assertEquals(3, got.getMeta().get("totalPurchases"));
    assertEquals(4, got.getMeta().get("totalAllPurchases"));
    verify(salesQueries, never()).billTotals(any(), any(), any());
    verify(salesQueries, never()).allTimeBills(any());
  }

  @Test
  void aCustomerWithNoBillInThisShopGivesNoCustomers() {
    when(salesQueries.customerTotals(eq("shop-1"), any(), any(), eq("other"))).thenReturn(List.of());

    assertTrue(service.getCustomerAnalytics("shop-1", START, END, 10, false, "other").getTopCustomers().isEmpty());
  }
}
