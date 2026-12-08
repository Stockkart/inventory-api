package com.inventory.analytics.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * Product analytics. Without a picked product: {@code products} (top N + "Other") and {@code summary}
 * over all products. With one: {@code productName}, {@code buyers} (top 50 by spend), {@code buyerSplit}
 * and {@code timeSeries} as well.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProductAnalyticsResponse {
  private String productId;
  private String productName;
  private ProductSummaryDto summary;
  private List<ProductSalesDto> products;
  private List<ProductBuyerDto> buyers;
  private List<ProductBuyerSplitDto> buyerSplit;
  private List<ProductTimePointDto> timeSeries;
  private Instant startDate;
  private Instant endDate;
}
