package com.inventory.analytics.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.analytics.rest.dto.response.ProductSalesDto;
import com.inventory.analytics.utils.AnalyticsSalesQueries.BuyerLine;
import com.inventory.analytics.utils.AnalyticsSalesQueries.LineGroup;
import com.inventory.analytics.utils.ProductAnalyticsUtils.BuyerStats;
import com.inventory.product.domain.model.PurchaseItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ProductAnalyticsUtilsTest {

  private final ProductAnalyticsUtils utils = new ProductAnalyticsUtils();

  private static LineGroup group(String name, int qty, String price, long lines, String bucket, Set<String> bills) {
    PurchaseItem item = new PurchaseItem();
    item.setName(name);
    item.setQuantity(BigDecimal.valueOf(qty));
    item.setBaseQuantity(qty);
    item.setPriceToRetail(new BigDecimal(price));
    return new LineGroup(item, lines, bucket, Instant.parse("2026-12-01T10:00:00Z"), bills);
  }

  @Test
  void productsBeyondTheLimitRollIntoOther() {
    List<LineGroup> groups =
        List.of(
            group("A", 1, "100", 3, null, null),
            group("B", 1, "50", 2, null, null),
            group("C", 1, "10", 1, null, null),
            group("D", 1, "5", 1, null, null));

    List<ProductSalesDto> ranked = utils.rankProducts(groups, Map.of(), 2);

    assertThat(ranked).extracting(ProductSalesDto::getName).containsExactly("A", "B", "Other (2)");
    assertThat(ranked.get(2).getRevenue()).isEqualByComparingTo("15");
    assertThat(ranked.get(2).getNumberOfSales()).isEqualTo(2);
  }

  @Test
  void buyersAreSplitIntoRepeatOneTimeAndWalkIn() {
    List<BuyerLine> lines =
        List.of(
            new BuyerLine(group("A", 2, "10", 1, "2026-12-01", Set.of("b1")), "c1", null),
            new BuyerLine(group("A", 1, "10", 1, "2026-12-02", Set.of("b2")), "c1", null),
            new BuyerLine(group("A", 1, "10", 1, "2026-12-02", Set.of("b3")), null, "Ravi"),
            new BuyerLine(group("A", 5, "10", 1, "2026-12-03", Set.of("b4")), null, null));
    // the repository is only used for names of identified customers; stub it out
    ProductAnalyticsUtils u = new ProductAnalyticsUtils();
    CustomerAnalyticsUtils customers = org.mockito.Mockito.mock(CustomerAnalyticsUtils.class);
    org.mockito.Mockito.when(customers.namesById(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(Map.of("c1", "Asha"));
    org.springframework.test.util.ReflectionTestUtils.setField(u, "customerUtils", customers);

    BuyerStats stats = u.buyerStats(lines);

    assertThat(stats.summary().getUniqueCustomers()).isEqualTo(2);
    assertThat(stats.summary().getRepeatCustomers()).isEqualTo(1);
    assertThat(stats.summary().getWalkInBills()).isEqualTo(1);
    assertThat(stats.summary().getNumberOfBills()).isEqualTo(4);
    assertThat(stats.summary().getQuantitySold()).isEqualTo(9);
    assertThat(stats.summary().getRevenue()).isEqualByComparingTo("90");
    // c1 bought on 2 bills, Ravi on 1: 3 bills over 2 customers
    assertThat(stats.summary().getPurchaseFrequency()).isEqualByComparingTo("1.50");
    assertThat(stats.buyers().get(0).getTimesBought()).isEqualTo(2);
    assertThat(stats.buyers().get(0).getCustomerName()).isEqualTo("Asha");
    assertThat(u.timeSeries(lines, "day")).extracting(p -> p.getPeriod()).containsExactly("2026-12-01", "2026-12-02", "2026-12-03");
  }
}
