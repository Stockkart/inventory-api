package com.inventory.analytics.service;

import com.inventory.analytics.rest.dto.response.ProductAnalyticsResponse;
import com.inventory.analytics.utils.AnalyticsSalesQueries;
import com.inventory.analytics.utils.AnalyticsSalesQueries.BuyerLine;
import com.inventory.analytics.utils.AnalyticsSalesQueries.LineGroup;
import com.inventory.analytics.utils.ProductAnalyticsUtils;
import com.inventory.analytics.utils.ProductAnalyticsUtils.BuyerStats;
import com.inventory.analytics.utils.constants.AnalyticsMetricsConstants;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.domain.model.Inventory;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@Transactional(readOnly = true)
public class ProductAnalyticsService {

  private static final int DEFAULT_TOP_N = 7;

  @Autowired private AnalyticsSalesQueries salesQueries;
  @Autowired private ProductAnalyticsUtils productUtils;
  @Autowired private MetricsWrapper metrics;

  /**
   * Product analytics for a period. One MongoDB aggregation either way: the shop's sale lines (no
   * product picked) or the picked product's lines per buyer and bucket.
   *
   * @param productId optional product to drill into
   * @param timeSeries day, week or month (only used with a product; defaults to day)
   * @param topN products ranked when no product is picked (defaults to 7, the rest roll into "Other")
   */
  public ProductAnalyticsResponse getProductAnalytics(
      String shopId, Instant startDate, Instant endDate, String productId, String timeSeries, Integer topN) {
    if (!StringUtils.hasText(shopId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated or shop not found");
    }
    metrics.record(
        AnalyticsMetricsConstants.QUERIES_TOTAL, 1, "module", AnalyticsMetricsConstants.MODULE, "operation", "product");
    try {
      if (endDate == null) {
        endDate = Instant.now();
      }
      if (startDate == null) {
        startDate = endDate.minus(30, ChronoUnit.DAYS);
      }
      int limit = topN == null || topN <= 0 ? DEFAULT_TOP_N : Math.min(topN, 50);
      String granularity = timeSeries == null || timeSeries.isBlank() ? "day" : timeSeries.toLowerCase();
      ProductAnalyticsResponse response = new ProductAnalyticsResponse();
      response.setStartDate(startDate);
      response.setEndDate(endDate);

      if (!StringUtils.hasText(productId)) {
        List<LineGroup> lines = salesQueries.lineGroups(shopId, startDate, endDate, null, false);
        response.setSummary(productUtils.summarizeAll(lines, salesQueries.billTotals(shopId, startDate, endDate).bills()));
        response.setProducts(productUtils.rankProducts(lines, salesQueries.lotsOf(lines), limit));
        return response;
      }

      List<Inventory> productLots = salesQueries.lotsOfProduct(shopId, productId);
      Map<String, Inventory> lots = productLots.stream().collect(Collectors.toMap(Inventory::getId, l -> l, (a, b) -> a));
      List<BuyerLine> lines = salesQueries.buyerLines(shopId, startDate, endDate, lots.keySet(), granularity);
      BuyerStats stats = productUtils.buyerStats(lines);
      response.setProductId(productId);
      response.setProductName(productLots.stream().map(Inventory::getName).filter(StringUtils::hasText).findFirst().orElse(null));
      response.setSummary(stats.summary());
      response.setBuyers(stats.buyers());
      response.setBuyerSplit(stats.split());
      response.setTimeSeries(productUtils.timeSeries(lines, granularity));
      return response;
    } catch (ValidationException e) {
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while getting product analytics: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error retrieving product analytics", e);
    } catch (Exception e) {
      log.error("Unexpected error while getting product analytics: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Failed to retrieve product analytics", e);
    }
  }
}
