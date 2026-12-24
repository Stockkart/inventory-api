package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

import com.inventory.pricing.api.PricingLookup;
import com.inventory.product.domain.model.Product;
import com.inventory.product.rest.dto.response.PurchaseSuggestionsResponse;
import com.inventory.product.rest.dto.response.PurchaseSuggestionsResponse.Item;
import com.inventory.product.service.PurchaseSuggestionQueries.CountLoss;
import com.inventory.product.service.PurchaseSuggestionQueries.LotRow;
import com.inventory.product.service.PurchaseSuggestionQueries.LotSales;
import com.inventory.product.service.PurchaseSuggestionQueries.Refunded;
import com.inventory.product.service.PurchaseSuggestionQueries.Usage;
import com.inventory.product.service.vertical.InventoryVerticalExtensionHandler;
import com.inventory.user.api.VendorDirectory;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Restock plans ingredients from real use: recipe use, throw-aways and count loss, plus direct sales. */
@ExtendWith(MockitoExtension.class)
class PurchaseSuggestionServiceUsageTest {

  private static final String SHOP = "shop-1";
  private static final Instant NOW = Instant.parse("2026-12-09T06:00:00Z");
  private static final Instant LONG_AGO = NOW.minus(Duration.ofDays(400));

  @Mock private PurchaseSuggestionQueries queries;
  @Mock private PricingLookup pricingLookup;
  @Mock private VendorDirectory vendorDirectory;
  @Mock private InventoryVerticalExtensionHandler extensionHandler;

  private PurchaseSuggestionService service;
  private final Map<String, LotSales> sold = new HashMap<>();
  private final Map<String, Refunded> refunded = new HashMap<>();
  private final Map<String, LotSales> used = new HashMap<>();
  private final List<CountLoss> counts = new ArrayList<>();
  private final List<LotRow> lots = new ArrayList<>();
  private final Map<String, Product> products = new HashMap<>();

  @BeforeEach
  void setUp() {
    service = new PurchaseSuggestionService(queries, pricingLookup, vendorDirectory, extensionHandler);
    lenient().when(queries.soldByLot(eq(SHOP), any(), eq(NOW))).thenReturn(sold);
    lenient().when(queries.refundedByLot(eq(SHOP), any(), eq(NOW))).thenReturn(refunded);
    lenient().when(queries.usage(eq(SHOP), any(), eq(NOW), any())).thenAnswer(c -> new Usage(used, counts));
    lenient().when(queries.lots(eq(SHOP), anyCollection())).thenReturn(lots);
    lenient().when(queries.products(anyCollection())).thenAnswer(c -> {
      Collection<String> ids = c.getArgument(0);
      Map<String, Product> out = new HashMap<>();
      ids.stream().filter(products::containsKey).forEach(id -> out.put(id, products.get(id)));
      return out;
    });
    lenient().when(pricingLookup.findAllById(anyIterable())).thenReturn(List.of());
    lenient().when(vendorDirectory.namesOf(anyCollection())).thenReturn(Map.of());
  }

  private void product(String id, Instant createdAt) {
    Product p = new Product();
    p.setId(id);
    p.setShopId(SHOP);
    p.setName(id);
    p.setBaseUnit("GMS");
    p.setCreatedAt(createdAt);
    products.put(id, p);
  }

  private void lot(String id, String productId, int stock, Instant createdAt) {
    lots.add(new LotRow(id, productId, stock, null, null, createdAt, null, null, null));
  }

  private static LotSales blocks(long... byBlock) {
    return new LotSales(byBlock, new long[PurchaseSuggestionMath.WEEKS], NOW.minus(Duration.ofDays(1)));
  }

  private CountLoss count(String productId, int daysAgo, long loss) {
    return new CountLoss(productId, NOW.minus(Duration.ofDays(daysAgo)), loss, List.of());
  }

  private static Item row(PurchaseSuggestionsResponse response, String productId) {
    return response.items().stream().filter(i -> i.productId().equals(productId)).findFirst().orElseThrow();
  }

  @Test
  void recipeUseAndWasteCountAsSales() {
    product("potato", LONG_AGO);
    lot("lot-1", "potato", 500, LONG_AGO);
    used.put("lot-1", blocks(3000, 3000, 3000));

    Item item = row(service.suggestions(SHOP, 30, NOW), "potato");

    assertThat(item.soldLast30()).isEqualTo(3000);
    assertThat(item.dailySale()).isEqualTo(100.0);
    assertThat(item.status()).isEqualTo("LOW");
  }

  @Test
  void usageAddsToDirectSalesAfterReturns() {
    product("milk", LONG_AGO);
    lot("lot-1", "milk", 1, LONG_AGO);
    sold.put("lot-1", blocks(300, 300, 300));
    refunded.put("lot-1", new Refunded(new long[] {60, 0, 0}, new long[PurchaseSuggestionMath.WEEKS]));
    used.put("lot-1", blocks(300, 300, 300));

    Item item = row(service.suggestions(SHOP, 30, NOW), "milk");

    assertThat(item.soldLast30()).isEqualTo(540);
    assertThat(item.soldLast90()).isEqualTo(1740);
  }

  @Test
  void countLossIsSpreadSinceThePreviousCount() {
    product("potato", LONG_AGO);
    lot("lot-1", "potato", 1, LONG_AGO);
    counts.add(count("potato", 20, 0));
    counts.add(count("potato", 10, 300));

    Item item = row(service.suggestions(SHOP, 30, NOW), "potato");

    assertThat(item.soldLast30()).isEqualTo(300);
    // oldest week first: 6 days in the week 14-21 days ago, 4 in the week 7-14 days ago, none on the count week
    List<Long> weeks = item.weeklySales();
    assertThat(weeks.get(12)).isZero();
    assertThat(weeks.get(11)).isEqualTo(120);
    assertThat(weeks.get(10)).isEqualTo(180);
  }

  @Test
  void countLossWithoutAnEarlierCountIsSpreadSinceFirstReceipt() {
    Instant received = NOW.minus(Duration.ofDays(40));
    product("potato", received);
    lot("lot-1", "potato", 1, received);
    counts.add(count("potato", 10, 300));

    Item item = row(service.suggestions(SHOP, 30, NOW), "potato");

    assertThat(item.soldLast30()).isEqualTo(200);
    assertThat(item.soldLast90()).isEqualTo(300);
  }

  @Test
  void foundExtraLowersUsageButNeverBelowZero() {
    product("cheese", LONG_AGO);
    lot("lot-1", "cheese", 1, LONG_AGO);
    used.put("lot-1", blocks(1000, 600, 0));
    product("onion", LONG_AGO);
    lot("lot-2", "onion", 1, LONG_AGO);
    used.put("lot-2", blocks(100, 600, 0));
    for (String id : List.of("cheese", "onion")) {
      counts.add(count(id, 15, 0));
    }
    for (String id : List.of("cheese", "onion")) {
      counts.add(count(id, 5, -300));
    }

    PurchaseSuggestionsResponse response = service.suggestions(SHOP, 30, NOW);

    assertThat(row(response, "cheese").soldLast30()).isEqualTo(700);
    assertThat(row(response, "onion").soldLast30()).isZero();
    assertThat(row(response, "onion").soldLast90()).isEqualTo(600);
  }

  @Test
  void aLotEmptiedByRecipesStaysOnTheShelfUntilItsLastUse() {
    product("potato", LONG_AGO);
    lot("lot-1", "potato", 0, LONG_AGO);
    used.put("lot-1", blocks(3000, 3000, 3000));

    Item item = row(service.suggestions(SHOP, 30, NOW), "potato");

    assertThat(item.status()).isEqualTo("OUT_OF_STOCK");
    assertThat(item.outOfStockDays()).isLessThanOrEqualTo(1);
  }

  @Test
  void countedLotsAreRead() {
    product("potato", LONG_AGO);
    counts.add(new CountLoss("potato", NOW.minus(Duration.ofDays(3)), 50, List.of("lot-z")));

    service.suggestions(SHOP, 30, NOW);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<String>> ids = ArgumentCaptor.forClass(Collection.class);
    verify(queries).lots(eq(SHOP), ids.capture());
    assertThat(ids.getValue()).contains("lot-z");
  }
}
