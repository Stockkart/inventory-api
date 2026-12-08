package com.inventory.analytics.utils;

import com.inventory.analytics.rest.dto.response.ProductBuyerDto;
import com.inventory.analytics.rest.dto.response.ProductBuyerSplitDto;
import com.inventory.analytics.rest.dto.response.ProductSalesDto;
import com.inventory.analytics.rest.dto.response.ProductSummaryDto;
import com.inventory.analytics.rest.dto.response.ProductTimePointDto;
import com.inventory.analytics.utils.AnalyticsSalesQueries.BuyerLine;
import com.inventory.analytics.utils.AnalyticsSalesQueries.LineGroup;
import com.inventory.product.domain.model.Inventory;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.domain.repository.CustomerRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Maths of the product analytics tab (all money is added up here, never in the frontend). */
@Component
public class ProductAnalyticsUtils {

  /** Buyers listed for one product; the cards and the pie use the full totals. */
  public static final int MAX_BUYERS = 50;

  @Autowired private CustomerRepository customerRepository;

  /** Top {@code limit} products by revenue, the rest rolled into one "Other" row. */
  public List<ProductSalesDto> rankProducts(List<LineGroup> groups, Map<String, Inventory> lots, int limit) {
    Map<String, ProductSalesDto> byProduct = new HashMap<>();
    for (LineGroup g : groups) {
      Inventory lot = g.lotId() == null ? null : lots.get(g.lotId());
      String productId = lot != null && lot.getProductId() != null ? lot.getProductId() : "name:" + g.line().getName();
      String name = lot != null && StringUtils.hasText(lot.getName()) ? lot.getName() : g.line().getName();
      ProductSalesDto dto =
          byProduct.computeIfAbsent(productId, k -> new ProductSalesDto(k.startsWith("name:") ? null : k, name == null ? "Unknown" : name, 0, BigDecimal.ZERO, 0));
      dto.setQuantitySold(dto.getQuantitySold() + g.times(g.baseQuantity()));
      dto.setRevenue(dto.getRevenue().add(g.times(SalesAnalyticsUtils.lineRevenue(g))));
      dto.setNumberOfSales(dto.getNumberOfSales() + g.times(1));
    }
    List<ProductSalesDto> sorted = new ArrayList<>(byProduct.values());
    sorted.sort(Comparator.comparing(ProductSalesDto::getRevenue).reversed());
    if (sorted.size() <= limit) {
      return sorted;
    }
    List<ProductSalesDto> out = new ArrayList<>(sorted.subList(0, limit));
    ProductSalesDto other = new ProductSalesDto(null, "Other (" + (sorted.size() - limit) + ")", 0, BigDecimal.ZERO, 0);
    for (ProductSalesDto d : sorted.subList(limit, sorted.size())) {
      other.setQuantitySold(other.getQuantitySold() + d.getQuantitySold());
      other.setRevenue(other.getRevenue().add(d.getRevenue()));
      other.setNumberOfSales(other.getNumberOfSales() + d.getNumberOfSales());
    }
    out.add(other);
    return out;
  }

  /** Summary over every product sold (no product picked). */
  public ProductSummaryDto summarizeAll(List<LineGroup> groups, long bills) {
    int units = 0;
    BigDecimal revenue = BigDecimal.ZERO;
    for (LineGroup g : groups) {
      units += g.times(g.baseQuantity());
      revenue = revenue.add(g.times(SalesAnalyticsUtils.lineRevenue(g)));
    }
    return new ProductSummaryDto(units, revenue, Math.toIntExact(bills), null, null, null, average(revenue, units));
  }

  private static BigDecimal average(BigDecimal revenue, int units) {
    return units > 0 ? revenue.divide(BigDecimal.valueOf(units), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
  }

  /** Per-buyer totals of the picked product. */
  private static final class Buyer {
    String customerId;
    String name;
    int quantity;
    BigDecimal amount = BigDecimal.ZERO;
    Instant last;
    final Set<String> bills = new HashSet<>();
  }

  /** The buyers of the picked product, repeat/one-time/walk-in split and summary. */
  public record BuyerStats(ProductSummaryDto summary, List<ProductBuyerDto> buyers, List<ProductBuyerSplitDto> split) {}

  public BuyerStats buyerStats(List<BuyerLine> lines) {
    Map<String, Buyer> buyers = new HashMap<>();
    Set<String> walkInBills = new HashSet<>();
    Set<String> allBills = new HashSet<>();
    int units = 0;
    BigDecimal revenue = BigDecimal.ZERO;
    for (BuyerLine b : lines) {
      LineGroup g = b.group();
      int q = g.times(g.baseQuantity());
      BigDecimal amount = g.times(SalesAnalyticsUtils.lineRevenue(g));
      units += q;
      revenue = revenue.add(amount);
      allBills.addAll(g.billIds());
      if (b.customerId() == null && b.customerName() == null) {
        walkInBills.addAll(g.billIds());
        continue;
      }
      String key = b.customerId() != null ? "ID:" + b.customerId() : "NAME:" + b.customerName();
      Buyer buyer = buyers.computeIfAbsent(key, k -> new Buyer());
      buyer.customerId = b.customerId();
      buyer.name = b.customerName() != null ? b.customerName() : buyer.name;
      buyer.quantity += q;
      buyer.amount = buyer.amount.add(amount);
      buyer.bills.addAll(g.billIds());
      if (g.lastSoldAt() != null && (buyer.last == null || g.lastSoldAt().isAfter(buyer.last))) {
        buyer.last = g.lastSoldAt();
      }
    }
    int repeat = 0;
    for (Buyer b : buyers.values()) {
      if (b.bills.size() >= 2) {
        repeat++;
      }
    }
    List<Buyer> top = new ArrayList<>(buyers.values());
    top.sort(Comparator.comparing((Buyer b) -> b.amount).reversed());
    if (top.size() > MAX_BUYERS) {
      top = top.subList(0, MAX_BUYERS);
    }
    Map<String, Customer> records = customersOf(top);
    List<ProductBuyerDto> out = new ArrayList<>();
    for (Buyer b : top) {
      Customer c = b.customerId == null ? null : records.get(b.customerId);
      String name = c != null && StringUtils.hasText(c.getName()) ? c.getName() : b.name;
      out.add(new ProductBuyerDto(b.customerId, name == null ? "Unknown" : name, b.bills.size(), b.quantity, b.amount, b.last));
    }
    List<ProductBuyerSplitDto> split =
        List.of(
            new ProductBuyerSplitDto("REPEAT", repeat),
            new ProductBuyerSplitDto("ONE_TIME", buyers.size() - repeat),
            new ProductBuyerSplitDto("WALK_IN", walkInBills.size()));
    ProductSummaryDto summary =
        new ProductSummaryDto(units, revenue, allBills.size(), buyers.size(), repeat, walkInBills.size(), average(revenue, units));
    return new BuyerStats(summary, out, split);
  }

  /** Customer records of the listed buyers, read once. */
  private Map<String, Customer> customersOf(List<Buyer> buyers) {
    Set<String> ids = new HashSet<>();
    for (Buyer b : buyers) {
      if (b.customerId != null) {
        ids.add(b.customerId);
      }
    }
    Map<String, Customer> out = new HashMap<>();
    if (!ids.isEmpty()) {
      for (Customer c : customerRepository.findAllById(ids)) {
        out.put(c.getId(), c);
      }
    }
    return out;
  }

  /** Quantity and revenue per chart bucket, oldest first. */
  public List<ProductTimePointDto> timeSeries(List<BuyerLine> lines, String granularity) {
    Map<String, ProductTimePointDto> points = new TreeMap<>();
    for (BuyerLine b : lines) {
      LineGroup g = b.group();
      if (g.bucket() == null) {
        continue;
      }
      ProductTimePointDto p =
          points.computeIfAbsent(AnalyticsPeriods.keyOf(g.bucket(), granularity), k -> new ProductTimePointDto(k, 0, BigDecimal.ZERO));
      p.setQuantity(p.getQuantity() + g.times(g.baseQuantity()));
      p.setRevenue(p.getRevenue().add(g.times(SalesAnalyticsUtils.lineRevenue(g))));
    }
    return new ArrayList<>(points.values());
  }
}
