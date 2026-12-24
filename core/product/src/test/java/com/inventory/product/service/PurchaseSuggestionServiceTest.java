package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.UnitConversion;
import com.inventory.product.rest.dto.response.PurchaseSuggestionsResponse;
import com.inventory.product.rest.dto.response.PurchaseSuggestionsResponse.Item;
import com.inventory.pricing.api.PricingLookup;
import com.inventory.pricing.api.PricingView;
import com.inventory.product.service.PurchaseSuggestionQueries.LotRow;
import com.inventory.product.service.PurchaseSuggestionQueries.LotSales;
import com.inventory.product.service.PurchaseSuggestionQueries.Refunded;
import com.inventory.product.service.PurchaseSuggestionQueries.Usage;
import com.inventory.product.service.vertical.InventoryVerticalExtensionHandler;
import com.inventory.user.api.VendorDirectory;
import java.math.BigDecimal;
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

@ExtendWith(MockitoExtension.class)
class PurchaseSuggestionServiceTest {

  private static final String SHOP = "shop-1";
  private static final Instant NOW = Instant.parse("2026-12-09T06:00:00Z");
  private static final Instant LONG_AGO = NOW.minus(Duration.ofDays(400));

  @Mock private PurchaseSuggestionQueries queries;
  @Mock private PricingLookup pricingLookup;
  @Mock private VendorDirectory vendorDirectory;
  @Mock private InventoryVerticalExtensionHandler extensionHandler;

  private PurchaseSuggestionService service;

  /** What each lot sold; `sold.put(lot, new long[] {...})` means its last sale was yesterday. */
  private final Map<String, long[]> sold = new HashMap<>();
  private final Map<String, Instant> lastSold = new HashMap<>();
  private final Map<String, long[]> weekly = new HashMap<>();
  private final Map<String, Refunded> refunded = new HashMap<>();
  private final List<LotRow> inStock = new ArrayList<>();
  private final List<LotRow> soldOut = new ArrayList<>();
  private final Map<String, Product> products = new HashMap<>();
  private final List<PricingView> pricing = new ArrayList<>();
  private final Map<String, String> vendors = new HashMap<>();
  /** What the shop's vertical keeps outside the lot (a pharmacy's expiry date and batch number). */
  private final Map<String, Map<String, Object>> verticalFields = new HashMap<>();

  @BeforeEach
  void setUp() {
    service = new PurchaseSuggestionService(queries, pricingLookup, vendorDirectory, extensionHandler);
    lenient().when(extensionHandler.loadExtensionFieldsBatch(eq(SHOP), any())).thenReturn(verticalFields);
    lenient().when(queries.soldByLot(eq(SHOP), any(), eq(NOW))).thenAnswer(call -> {
      Map<String, LotSales> out = new HashMap<>();
      sold.forEach((lot, units) ->
          out.put(
              lot,
              new LotSales(
                  units,
                  weekly.getOrDefault(lot, new long[PurchaseSuggestionMath.WEEKS]),
                  lastSold.getOrDefault(lot, NOW.minus(Duration.ofDays(1))))));
      return out;
    });
    lenient().when(queries.refundedByLot(eq(SHOP), any(), eq(NOW))).thenReturn(refunded);
    lenient().when(queries.usage(eq(SHOP), any(), eq(NOW), any())).thenReturn(Usage.NONE);
    lenient().when(queries.lots(eq(SHOP), anyCollection())).thenAnswer(call -> {
      List<LotRow> all = new ArrayList<>(inStock);
      all.addAll(soldOut);
      return all;
    });
    lenient().when(queries.products(anyCollection())).thenAnswer(call -> {
      Collection<String> ids = call.getArgument(0);
      Map<String, Product> found = new HashMap<>();
      for (String id : ids) {
        if (products.containsKey(id)) {
          found.put(id, products.get(id));
        }
      }
      return found;
    });
    lenient().when(pricingLookup.findAllById(anyIterable())).thenReturn(pricing);
    lenient().when(vendorDirectory.namesOf(anyCollection())).thenReturn(vendors);
  }

  private Product product(String id, String name, Integer packSize) {
    Product p = new Product();
    p.setId(id);
    p.setShopId(SHOP);
    p.setName(name);
    p.setCompanyName("Cipla");
    p.setBaseUnit("TBS");
    p.setCreatedAt(LONG_AGO);
    if (packSize != null) {
      p.setUnitConversions(new UnitConversion("PAC", packSize));
    }
    products.put(id, p);
    return p;
  }

  private static LotRow lot(String id, String productId, int base, Instant expiry) {
    return new LotRow(id, productId, base, null, expiry, LONG_AGO, null, null, null);
  }

  /** A lot received {@code daysAgo} days ago from {@code vendorId}, costed by {@code pricingId}. */
  private static LotRow lot(String id, String productId, int base, int daysAgo, String vendorId, String pricingId) {
    return new LotRow(id, productId, base, null, null, NOW.minus(Duration.ofDays(daysAgo)), vendorId, pricingId, null);
  }

  private static PricingView cost(String pricingId, String costPrice, String effectiveCostPrice) {
    return PricingView.builder()
        .id(pricingId)
        .costPrice(costPrice == null ? null : new BigDecimal(costPrice))
        .effectiveCostPrice(effectiveCostPrice == null ? null : new BigDecimal(effectiveCostPrice))
        .build();
  }

  private Item only(PurchaseSuggestionsResponse response) {
    assertThat(response.items()).hasSize(1);
    return response.items().get(0);
  }

  @Test
  void addsUpTheSalesAndStockOfEveryLotOfOneProduct() {
    product("p1", "Paracetamol 500mg", 10);
    inStock.add(lot("lot-a", "p1", 70, null));
    inStock.add(lot("lot-b", "p1", 50, null));
    soldOut.add(lot("lot-c", "p1", 0, null));
    sold.put("lot-a", new long[] {100, 60, 0});
    sold.put("lot-b", new long[] {10, 0, 0});
    sold.put("lot-c", new long[] {200, 250, 280}); // sold out, still this product's demand

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.productId()).isEqualTo("p1");
    assertThat(item.name()).isEqualTo("Paracetamol 500mg");
    assertThat(item.soldLast30()).isEqualTo(310);
    assertThat(item.soldLast90()).isEqualTo(900);
    assertThat(item.dailySale()).isEqualTo(10.17);
    assertThat(item.stock()).isEqualTo(120);
    assertThat(item.daysLeft()).isEqualTo(11);
    assertThat(item.suggestedQuantity()).isEqualTo(246);
    assertThat(item.suggestedPacks()).isEqualTo(25);
    assertThat(item.packUnit()).isEqualTo("PAC");
    assertThat(item.packUnitLabel()).isEqualTo("PACKS");
    assertThat(item.baseUnit()).isEqualTo("TBS");
    assertThat(item.baseUnitLabel()).isEqualTo("TABLETS");
    assertThat(item.packSize()).isEqualTo(10);
    assertThat(item.status()).isEqualTo("LOW");
  }

  @Test
  void readsTheLotsOnceNamingTheLotsThatSold() {
    product("p1", "Paracetamol 500mg", null);
    inStock.add(lot("lot-a", "p1", 5, null));
    sold.put("lot-a", new long[] {30, 30, 30});
    sold.put("lot-gone", new long[] {30, 30, 30});

    service.suggestions(SHOP, 30, NOW);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<String>> ids = ArgumentCaptor.forClass(Collection.class);
    verify(queries).lots(eq(SHOP), ids.capture());
    assertThat(ids.getValue()).containsExactlyInAnyOrder("lot-a", "lot-gone");
  }

  @Test
  void aShopThatSoldAndUsedNothingIsAnsweredFromTheSalesAndUsageReads() {
    product("p1", "Idle", null);
    inStock.add(lot("lot-a", "p1", 5, null));

    PurchaseSuggestionsResponse response = service.suggestions(SHOP, 30, NOW);

    assertThat(response.items()).isEmpty();
    verify(queries).soldByLot(eq(SHOP), any(), any());
    verify(queries).usage(eq(SHOP), any(), any(), any());
    verify(queries, never()).refundedByLot(any(), any(), any());
    verify(queries, never()).lots(any(), anyCollection());
    verify(queries, never()).products(anyCollection());
    verifyNoInteractions(pricingLookup, vendorDirectory, extensionHandler);
  }

  @Test
  void readsOnlyTheProductsThatSold() {
    product("p-selling", "Selling", null);
    product("p-idle", "Idle", null);
    inStock.add(lot("lot-1", "p-selling", 1, null));
    inStock.add(lot("lot-2", "p-idle", 3, null));
    sold.put("lot-1", new long[] {30, 30, 30});

    service.suggestions(SHOP, 30, NOW);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<String>> ids = ArgumentCaptor.forClass(Collection.class);
    verify(queries).products(ids.capture());
    assertThat(ids.getValue()).containsExactly("p-selling");
  }

  @Test
  void leavesOutWhatCustomersBroughtBack() {
    product("p1", "Paracetamol 500mg", null);
    inStock.add(lot("lot-a", "p1", 1, null));
    sold.put("lot-a", new long[] {300, 300, 300});
    long[] returnedByWeek = new long[PurchaseSuggestionMath.WEEKS];
    returnedByWeek[1] = 60;
    refunded.put("lot-a", new Refunded(new long[] {60, 0, 0}, returnedByWeek));
    long[] soldByWeek = new long[PurchaseSuggestionMath.WEEKS];
    java.util.Arrays.fill(soldByWeek, 70);
    weekly.put("lot-a", soldByWeek);

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.soldLast30()).isEqualTo(240);
    assertThat(item.soldLast90()).isEqualTo(840);
    assertThat(item.dailySale()).isEqualTo(9.0); // (3*240 + 2*300 + 300) / 180
    // oldest week first; the refund comes off the week of the sale it reverses (one week ago)
    assertThat(item.weeklySales()).hasSize(13).endsWith(70L, 10L, 70L).startsWith(70L);
  }

  @Test
  void addsUpTheWeeklySalesOfEveryLotOldestWeekFirst() {
    product("p1", "Paracetamol 500mg", null);
    inStock.add(lot("lot-a", "p1", 1, null));
    soldOut.add(lot("lot-b", "p1", 0, null));
    sold.put("lot-a", new long[] {30, 30, 30});
    sold.put("lot-b", new long[] {30, 30, 30});
    long[] a = new long[PurchaseSuggestionMath.WEEKS];
    long[] b = new long[PurchaseSuggestionMath.WEEKS];
    a[0] = 5; // this week
    b[0] = 2;
    b[12] = 9; // thirteen weeks ago
    weekly.put("lot-a", a);
    weekly.put("lot-b", b);

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.weeklySales()).containsExactly(9L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 7L);
  }

  @Test
  void listsTheLotsInStockEarliestExpiryFirst() {
    product("p1", "Syrup", null);
    Instant soon = NOW.plus(Duration.ofDays(20));
    Instant later = NOW.plus(Duration.ofDays(200));
    inStock.add(new LotRow("lot-never", "p1", 5, null, null, LONG_AGO, null, null, "B-NEVER"));
    inStock.add(new LotRow("lot-later", "p1", 7, null, later, LONG_AGO, null, null, "B-LATER"));
    inStock.add(new LotRow("lot-soon", "p1", 3, null, soon, LONG_AGO, null, null, null));
    soldOut.add(lot("lot-empty", "p1", 0, null));
    sold.put("lot-soon", new long[] {300, 300, 300});

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.lots()).extracting(PurchaseSuggestionsResponse.Lot::batchNo)
        .containsExactly(null, "B-LATER", "B-NEVER");
    assertThat(item.lots()).extracting(PurchaseSuggestionsResponse.Lot::quantity).containsExactly(3L, 7L, 5L);
    assertThat(item.lots().get(0).expiryDate()).isEqualTo(soon);
  }

  @Test
  void saysWhetherTheProductIsSellingFasterThanTheMonthBefore() {
    product("p-up", "Rising", null);
    product("p-flat", "Steady", null);
    soldOut.add(lot("lot-up", "p-up", 0, null));
    soldOut.add(lot("lot-flat", "p-flat", 0, null));
    lastSold.put("lot-up", NOW);
    lastSold.put("lot-flat", NOW);
    sold.put("lot-up", new long[] {360, 300, 300});
    sold.put("lot-flat", new long[] {300, 300, 300});

    PurchaseSuggestionsResponse response = service.suggestions(SHOP, 30, NOW);

    assertThat(response.items()).extracting(Item::name, Item::trendPercent)
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple("Rising", 20), org.assertj.core.groups.Tuple.tuple("Steady", 0));
  }

  @Test
  void leavesOutTheDaysTheProductWasOutOfStock() {
    // One lot sold out 40 days ago; the next arrived 26 days ago. Days 40 to 26 had none on the shelf.
    product("p1", "Paracetamol 500mg", null);
    soldOut.add(lot("lot-old", "p1", 0, null));
    inStock.add(lot("lot-new", "p1", 100, 26, null, null));
    sold.put("lot-old", new long[] {0, 200, 300});
    lastSold.put("lot-old", NOW.minus(Duration.ofDays(40)));
    sold.put("lot-new", new long[] {260, 0, 0});

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.outOfStockDays()).isEqualTo(14);
    // on the shelf 26, 20 and 30 days of the three blocks
    assertThat(item.dailySale()).isEqualTo(10.0); // (3*260 + 2*200 + 300) / (3*26 + 2*20 + 30)
    assertThat(item.suggestedQuantity()).isEqualTo(260); // 10 a day for 36 days, less 100
  }

  @Test
  void namesTheVendorAndCostOfTheLatestLot() {
    product("p1", "Paracetamol 500mg", 10);
    soldOut.add(lot("lot-old", "p1", 0, 95, "v-old", "price-old"));
    inStock.add(lot("lot-new", "p1", 100, 20, "v-new", "price-new"));
    sold.put("lot-old", new long[] {0, 300, 300});
    sold.put("lot-new", new long[] {300, 0, 0});
    pricing.add(cost("price-new", "16.00", "14.50"));
    pricing.add(cost("price-old", "12.00", null));
    vendors.put("v-new", "Karnataka Traders");
    vendors.put("v-old", "Old Supplier");

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.vendorId()).isEqualTo("v-new");
    assertThat(item.vendorName()).isEqualTo("Karnataka Traders");
    assertThat(item.unitCost()).isEqualByComparingTo("14.50"); // landed cost, not the list cost
    assertThat(item.suggestedPacks()).isEqualTo(26); // 260 tablets in packs of 10
    assertThat(item.estimatedCost()).isEqualByComparingTo("377.00"); // 26 packs at 14.50

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Iterable<String>> pricingIds = ArgumentCaptor.forClass(Iterable.class);
    verify(pricingLookup).findAllById(pricingIds.capture());
    assertThat(pricingIds.getValue()).containsExactly("price-new");
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<String>> vendorIds = ArgumentCaptor.forClass(Collection.class);
    verify(vendorDirectory).namesOf(vendorIds.capture());
    assertThat(vendorIds.getValue()).containsExactly("v-new");
  }

  @Test
  void aProductWithNoVendorOrCostHasNeither() {
    product("p1", "Loose item", null);
    soldOut.add(lot("lot-a", "p1", 0, null));
    sold.put("lot-a", new long[] {30, 30, 30});

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.vendorId()).isNull();
    assertThat(item.vendorName()).isNull();
    assertThat(item.unitCost()).isNull();
    assertThat(item.estimatedCost()).isNull();
    verifyNoInteractions(pricingLookup, vendorDirectory);
  }

  @Test
  void aVendorThatNoLongerExistsIsNoVendor() {
    product("p1", "Paracetamol 500mg", null);
    soldOut.add(lot("lot-a", "p1", 0, 80, "v-deleted", null));
    sold.put("lot-a", new long[] {30, 30, 30});

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.vendorId()).isNull();
    assertThat(item.vendorName()).isNull();
  }

  @Test
  void readsThreeThirtyDayBlocksNewestFirst() {
    service.suggestions(SHOP, 30, NOW);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<Instant>> starts = ArgumentCaptor.forClass(List.class);
    verify(queries).soldByLot(eq(SHOP), starts.capture(), eq(NOW));
    assertThat(starts.getValue())
        .containsExactly(
            NOW.minus(Duration.ofDays(30)), NOW.minus(Duration.ofDays(60)), NOW.minus(Duration.ofDays(90)));
  }

  @Test
  void leavesOutProductsWithEnoughStockOrNoSales() {
    product("p-plenty", "Plenty", null);
    product("p-idle", "Idle", null);
    inStock.add(lot("lot-1", "p-plenty", 5000, null));
    inStock.add(lot("lot-2", "p-idle", 3, null));
    sold.put("lot-1", new long[] {30, 30, 30});

    PurchaseSuggestionsResponse response = service.suggestions(SHOP, 30, NOW);

    assertThat(response.items()).isEmpty();
    assertThat(response.counts().toBuy()).isZero();
  }

  @Test
  void leavesOutALotWithNoProduct() {
    inStock.add(lot("lot-legacy", null, 1, null));
    sold.put("lot-legacy", new long[] {90, 90, 90});

    assertThat(service.suggestions(SHOP, 30, NOW).items()).isEmpty();
  }

  @Test
  void doesNotCountStockThatHasExpired() {
    product("p1", "Syrup", null);
    inStock.add(lot("lot-old", "p1", 80, NOW.minus(Duration.ofDays(3))));
    sold.put("lot-old", new long[] {30, 30, 30});

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.stock()).isEqualTo(80);
    assertThat(item.usableStock()).isZero();
    assertThat(item.status()).isEqualTo("OUT_OF_STOCK");
    assertThat(item.outOfStockDays()).isEqualTo(3); // off the shelf since it expired
    assertThat(item.suggestedQuantity()).isEqualTo(38); // 180 sold over 171 shelf-weighted days
  }

  @Test
  void readsExpiryAndBatchFromTheVerticalWhenTheLotCarriesNeither() {
    // A pharmacy lot: the lot document has no expiry date; the medical extension holds it.
    product("p1", "Syrup", null);
    inStock.add(lot("lot-a", "p1", 80, null));
    sold.put("lot-a", new long[] {30, 30, 30});
    verticalFields.put("lot-a", Map.of("expiryDate", NOW.plus(Duration.ofDays(10)), "batchNo", "BX-77"));

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.usableStock()).isEqualTo(10); // 1 a day until it expires in 10 days
    assertThat(item.suggestedQuantity()).isEqualTo(26);
    assertThat(item.lots()).extracting(PurchaseSuggestionsResponse.Lot::batchNo).containsExactly("BX-77");
    assertThat(item.lots().get(0).expiryDate()).isEqualTo(NOW.plus(Duration.ofDays(10)));
  }

  @Test
  void asksTheVerticalOnlyAboutLotsInStockOfProductsThatSold() {
    product("p-selling", "Selling", null);
    product("p-idle", "Idle", null);
    inStock.add(lot("lot-stock", "p-selling", 5, null));
    soldOut.add(lot("lot-empty", "p-selling", 0, null));
    inStock.add(lot("lot-idle", "p-idle", 9, null));
    sold.put("lot-stock", new long[] {30, 30, 30});
    sold.put("lot-empty", new long[] {30, 30, 30});

    service.suggestions(SHOP, 30, NOW);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<String>> ids = ArgumentCaptor.forClass(List.class);
    verify(extensionHandler).loadExtensionFieldsBatch(eq(SHOP), ids.capture());
    assertThat(ids.getValue()).containsExactly("lot-stock");
  }

  @Test
  void aLegacyLotWithoutABaseCountUsesItsCountTimesThePackSize() {
    product("p1", "Old stock", 10);
    inStock.add(new LotRow("lot-legacy", "p1", null, new BigDecimal("2.5"), null, LONG_AGO, null, null, null));
    sold.put("lot-legacy", new long[] {300, 300, 300});

    assertThat(only(service.suggestions(SHOP, 30, NOW)).stock()).isEqualTo(25);
  }

  @Test
  void aUnitTheCatalogDoesNotKnowKeepsItsOwnName() {
    product("p1", "Old stock", null).setBaseUnit("STRIP");
    soldOut.add(lot("lot-1", "p1", 0, null));
    sold.put("lot-1", new long[] {30, 30, 30});

    Item item = only(service.suggestions(SHOP, 30, NOW));

    assertThat(item.baseUnitLabel()).isEqualTo("STRIP");
    assertThat(item.packUnitLabel()).isNull();
  }

  @Test
  void aProductStockedLastWeekIsListedAsTooNewWithoutAQuantity() {
    Product fresh = product("p-new", "New launch", null);
    fresh.setCreatedAt(NOW.minus(Duration.ofDays(5)));
    inStock.add(lot("lot-new", "p-new", 4, 5, null, null));
    sold.put("lot-new", new long[] {20, 0, 0});

    PurchaseSuggestionsResponse response = service.suggestions(SHOP, 30, NOW);

    Item item = only(response);
    assertThat(item.status()).isEqualTo("TOO_NEW");
    assertThat(item.suggestedQuantity()).isNull();
    assertThat(response.counts().tooNew()).isEqualTo(1);
    assertThat(response.counts().toBuy()).isZero();
  }

  @Test
  void listsOutOfStockFirstThenWhateverRunsOutSoonest() {
    product("p-out-slow", "Out, slow seller", null);
    product("p-out-fast", "Out, fast seller", null);
    product("p-2-days", "Two days left", null);
    product("p-9-days", "Nine days left", null);
    soldOut.add(lot("lot-os", "p-out-slow", 0, null));
    soldOut.add(lot("lot-of", "p-out-fast", 0, null));
    inStock.add(lot("lot-2", "p-2-days", 2, null));
    inStock.add(lot("lot-9", "p-9-days", 9, null));
    sold.put("lot-os", new long[] {3, 3, 3});
    sold.put("lot-of", new long[] {300, 300, 300});
    sold.put("lot-2", new long[] {30, 30, 30});
    sold.put("lot-9", new long[] {30, 30, 30});

    PurchaseSuggestionsResponse response = service.suggestions(SHOP, 30, NOW);

    assertThat(response.items()).extracting(Item::productId)
        .containsExactly("p-out-fast", "p-out-slow", "p-2-days", "p-9-days");
    assertThat(response.counts().toBuy()).isEqualTo(4);
    assertThat(response.counts().outOfStock()).isEqualTo(2);
  }

  @Test
  void reportsThePeriodItsMarginAndTheLookBack() {
    PurchaseSuggestionsResponse response = service.suggestions(SHOP, 15, NOW);

    assertThat(response.coverDays()).isEqualTo(15);
    assertThat(response.safetyDays()).isEqualTo(3);
    assertThat(response.lookbackDays()).isEqualTo(90);
  }

  @Test
  void coversThirtyDaysWhenNoPeriodIsGiven() {
    assertThat(service.suggestions(SHOP, null, NOW).coverDays()).isEqualTo(30);
  }

  @Test
  void acceptsAnyPeriodFromOneDayToNinety() {
    assertThat(service.suggestions(SHOP, 1, NOW).coverDays()).isEqualTo(1);
    assertThat(service.suggestions(SHOP, 45, NOW).coverDays()).isEqualTo(45);
    PurchaseSuggestionsResponse longest = service.suggestions(SHOP, 90, NOW);
    assertThat(longest.coverDays()).isEqualTo(90);
    assertThat(longest.safetyDays()).isEqualTo(18);
  }

  @Test
  void aLongerPeriodAsksForMoreOfTheSameProduct() {
    product("p1", "Paracetamol 500mg", null);
    inStock.add(lot("lot-a", "p1", 100, null));
    sold.put("lot-a", new long[] {300, 300, 300});

    long forThirty = only(service.suggestions(SHOP, 30, NOW)).suggestedQuantity();
    long forSixty = only(service.suggestions(SHOP, 60, NOW)).suggestedQuantity();

    assertThat(forThirty).isEqualTo(260); // 10 a day for 30 + 6 days, less 100
    assertThat(forSixty).isEqualTo(620); // 10 a day for 60 + 12 days, less 100
  }

  @Test
  void refusesAPeriodOutsideOneToNinetyDays() {
    for (int days : new int[] {0, -5, 91, 365}) {
      assertThatThrownBy(() -> service.suggestions(SHOP, days, NOW))
          .isInstanceOf(ValidationException.class)
          .hasMessageContaining("between 1 and 90");
    }
    verifyNoInteractions(queries, pricingLookup, vendorDirectory);
  }

  @Test
  void sendsAtMostTheRowLimitButCountsEveryProduct() {
    int total = PurchaseSuggestionService.MAX_TO_BUY_ROWS + 20;
    for (int i = 0; i < total; i++) {
      product("p" + i, "Item " + i, null);
      soldOut.add(lot("lot" + i, "p" + i, 0, null));
      sold.put("lot" + i, new long[] {30, 30, 30});
    }

    PurchaseSuggestionsResponse response = service.suggestions(SHOP, 30, NOW);

    assertThat(response.items()).hasSize(PurchaseSuggestionService.MAX_TO_BUY_ROWS);
    assertThat(response.counts().toBuy()).isEqualTo(total);
  }
}
