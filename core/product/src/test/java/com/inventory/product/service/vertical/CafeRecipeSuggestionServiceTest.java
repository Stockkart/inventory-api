package com.inventory.product.service.vertical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeRecipeSuggestionMark;
import com.inventory.product.domain.model.CafeStockCount;
import com.inventory.product.domain.model.Product;
import com.inventory.product.rest.dto.request.CafeRecipeSuggestionActionRequest;
import com.inventory.product.rest.dto.request.SaveCafeRecipeRequest;
import com.inventory.product.rest.dto.response.CafeRecipeSuggestionsResponse.Suggestion;
import com.inventory.product.service.vertical.CafeRecipeSuggestionReads.Figures;
import com.inventory.user.api.ShopPermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Suggestions between an ingredient's two latest counts. The reads are faked per bucket: with two
 * counts, bucket 1 is the window and bucket 0 is after the closing count.
 */
@ExtendWith(MockitoExtension.class)
class CafeRecipeSuggestionServiceTest {

  static final String SHOP = "shop-1";
  static final String OWNER = "owner";
  static final Instant NOW = Instant.now();
  static final String HALF = "menu:pizza@half";
  static final String FULL = "menu:pizza@full";
  static final String THIN = "extra:crust=thin";

  @Mock CafeRecipeSuggestionReads reads;
  @Mock CafeRecipeService recipeService;
  @Mock ShopPermissions permissions;

  CafeRecipeSuggestionService service;
  final List<CafeStockCount> counts = new ArrayList<>();
  final List<CafeRecipe> recipes = new ArrayList<>();
  final List<CafeRecipeSuggestionMark> marks = new ArrayList<>();
  Instant firstRecipeAt = NOW.minus(Duration.ofDays(60));
  // per bucket (index 1 = the window when there are two counts)
  final Map<String, long[]> expected = new HashMap<>();
  final Map<String, long[]> plates = new HashMap<>();
  final Map<String, Instant[]> firstSale = new HashMap<>();
  final Map<String, long[]> received = new HashMap<>();
  long[] unknownUse = new long[3];

  @BeforeEach
  void setUp() {
    service = new CafeRecipeSuggestionService(reads, recipeService, permissions);
    lenient().when(permissions.hasManagerAccess(SHOP, OWNER)).thenReturn(true);
    lenient().when(reads.counts(eq(SHOP), any())).thenReturn(counts);
    lenient().when(reads.firstRecipeAt(SHOP)).thenAnswer(c -> firstRecipeAt);
    lenient().when(reads.recipes(SHOP)).thenReturn(recipes);
    lenient().when(reads.marks(eq(SHOP), anyCollection())).thenReturn(marks);
    lenient().when(reads.lotsOf(eq(SHOP), anyCollection())).thenReturn(Map.of());
    lenient().when(reads.products(eq(SHOP), anyCollection())).thenReturn(Map.of("potato", product("potato", "Potato")));
    lenient().when(recipeService.loadMenu(SHOP)).thenReturn(CafeRecipeTargetsTest.menu());
    lenient().when(reads.figures(eq(SHOP), any(), any(), any(), anyCollection())).thenAnswer(c -> {
      List<Instant> starts = c.getArgument(1);
      int n = starts.size();
      long[] unknown = new long[n];
      System.arraycopy(unknownUse, 0, unknown, 0, Math.min(n, unknownUse.length));
      return new Figures(expected, unknown, plates, firstSale, received, Map.of(), Map.of(), Map.of(), Map.of());
    });
    lenient().when(reads.recipe(eq(SHOP), anyString())).thenAnswer(c -> recipes.stream()
        .filter(r -> r.getTarget().equals(c.getArgument(1))).findFirst().orElse(null));
  }

  static Product product(String id, String name) {
    Product p = new Product();
    p.setId(id);
    p.setShopId(SHOP);
    p.setName(name);
    p.setBaseUnit("GMS");
    return p;
  }

  CafeStockCount count(String id, int daysAgo, String productId, int counted) {
    CafeStockCount c = new CafeStockCount();
    c.setId(id);
    c.setShopId(SHOP);
    c.setCountedAt(NOW.minus(Duration.ofDays(daysAgo)));
    CafeStockCount.Line line = new CafeStockCount.Line();
    line.setProductId(productId);
    line.setCounted(counted);
    line.setSystemAtEntry(counted);
    line.setSystemAtSave(counted); // nothing sold between entry and save: stock after save = counted
    c.setLines(new ArrayList<>(List.of(line)));
    counts.add(c);
    return c;
  }

  CafeRecipe recipe(String target, int updatedDaysAgo, String productId, int quantity) {
    CafeRecipe r = new CafeRecipe();
    r.setId(CafeRecipe.idOf(SHOP, target));
    r.setShopId(SHOP);
    r.setTarget(target);
    r.setUpdatedAt(NOW.minus(Duration.ofDays(updatedDaysAgo)));
    CafeRecipe.Line line = new CafeRecipe.Line();
    line.setProductId(productId);
    line.setQuantity(quantity);
    r.setLines(new ArrayList<>(List.of(line)));
    recipes.add(r);
    return r;
  }

  void addLine(CafeRecipe r, String productId, int quantity) {
    CafeRecipe.Line line = new CafeRecipe.Line();
    line.setProductId(productId);
    line.setQuantity(quantity);
    r.getLines().add(line);
  }

  void sold(String ref, long plateCount, int firstDaysAgo) {
    plates.put(ref, new long[] {0, plateCount});
    firstSale.put(ref, new Instant[] {null, NOW.minus(Duration.ofDays(firstDaysAgo))});
  }

  /** Potato counted 5000 g 20 days ago and 1000 g 2 days ago (4000 g really used); pizza half asks 200 g. */
  void halfUsedPotato() {
    count("c1", 20, "potato", 5000);
    count("c2", 2, "potato", 1000);
    recipe(HALF, 40, "potato", 200);
    expected.put("potato", new long[] {0, 8000}); // 40 plates x 200 g
    sold(HALF, 40, 19);
  }

  static CafeRecipeSuggestionActionRequest action(String countId, String target, String productId) {
    CafeRecipeSuggestionActionRequest r = new CafeRecipeSuggestionActionRequest();
    r.setCountId(countId);
    r.setTarget(target);
    r.setProductId(productId);
    return r;
  }

  List<Suggestion> list() {
    return service.list(SHOP, OWNER).getSuggestions();
  }

  @Test
  void aCashierIsRefusedWithNothingRead() {
    when(permissions.hasManagerAccess(SHOP, "cashier")).thenReturn(false);

    assertThatThrownBy(() -> service.list(SHOP, "cashier")).isInstanceOf(BaseException.class)
        .hasMessageContaining("owner or a manager");
    assertThatThrownBy(() -> service.accept(SHOP, "cashier", action("c2", HALF, "potato")))
        .isInstanceOf(BaseException.class);
    assertThatThrownBy(() -> service.ignore(SHOP, "cashier", action("c2", HALF, "potato")))
        .isInstanceOf(BaseException.class);
    verifyNoInteractions(reads, recipeService);
  }

  @Test
  void fewerThanTwoCountsGivesNothing() {
    halfUsedPotato();
    counts.remove(0);

    assertThat(list()).isEmpty();
    verify(reads, never()).figures(any(), any(), any(), any(), anyCollection());
  }

  @Test
  void aSuggestionForOneRecipe() {
    halfUsedPotato();

    List<Suggestion> out = list();

    assertThat(out).hasSize(1);
    Suggestion s = out.get(0);
    assertThat(s.getName()).isEqualTo("Potato");
    assertThat(s.getOpeningCountId()).isEqualTo("c1");
    assertThat(s.getClosingCountId()).isEqualTo("c2");
    assertThat(s.getRealUse()).isEqualTo(4000);
    assertThat(s.getExpected()).isEqualTo(8000);
    assertThat(s.getRatio()).isEqualTo(0.5);
    assertThat(s.getPlates()).isEqualTo(40);
    assertThat(s.getNote()).isNull();
    assertThat(s.getLines()).singleElement().satisfies(l -> {
      assertThat(l.getTarget()).isEqualTo(HALF);
      assertThat(l.getDishName()).isEqualTo("Pizza");
      assertThat(l.getPortionName()).isEqualTo("Half");
      assertThat(l.getCurrent()).isEqualTo(200);
      assertThat(l.getSuggested()).isEqualTo(100);
    });
  }

  @Test
  void theWindowUsesStockRightAfterTheSaveNotTheTypedCount() {
    halfUsedPotato();
    // closing count typed 1000 against 1400 on the sheet; 2 pizzas (400 g) sold before it was saved
    CafeStockCount.Line closing = counts.get(1).getLines().get(0);
    closing.setSystemAtEntry(1400);
    closing.setSystemAtSave(1000);
    closing.setApplied(-400); // stock after the save: 600
    expected.put("potato", new long[] {0, 8800}); // those 2 plates are in the window too

    Suggestion s = list().get(0);

    assertThat(s.getRealUse()).isEqualTo(4400); // 5000 - 600, not 5000 - 1000
    assertThat(s.getRatio()).isEqualTo(0.5);
    assertThat(s.getLines().get(0).getSuggested()).isEqualTo(100);
  }

  @Test
  void receivedStockCountsAsAvailable() {
    halfUsedPotato();
    received.put("potato", new long[] {0, 4000}); // 5000 + 4000 - 1000 = 8000: matches the recipe

    assertThat(list()).isEmpty();
  }

  @Test
  void oneIngredientInThreeRecipesListsEach() {
    halfUsedPotato();
    recipe(FULL, 40, "potato", 300);
    recipe(THIN, 40, "potato", 50);

    Suggestion s = list().get(0);

    assertThat(s.getRecipeCount()).isEqualTo(3);
    assertThat(s.getNote()).isEqualTo("Potato is used in 3 recipes; the gap may come from any of them");
    assertThat(s.getLines()).extracting(l -> l.getTarget() + "=" + l.getSuggested())
        .containsExactly(HALF + "=100", FULL + "=150", THIN + "=25");
  }

  @Test
  void under20PlatesGivesNothing() {
    halfUsedPotato();
    sold(HALF, 19, 19);

    assertThat(list()).isEmpty();
  }

  @Test
  void aDishSoldWithoutARecipeBlocksTheWindow() {
    halfUsedPotato();
    unknownUse = new long[] {0, 1, 0};

    assertThat(list()).isEmpty();
  }

  @Test
  void somethingUnknownAfterTheClosingCountDoesNotBlock() {
    halfUsedPotato();
    unknownUse = new long[] {5, 0, 0};

    assertThat(list()).hasSize(1);
  }

  @Test
  void noIngredientsToTrackDoesNotBlockOrCount() {
    halfUsedPotato();
    CafeRecipe none = new CafeRecipe();
    none.setTarget("menu:chai");
    none.setNoIngredients(true);
    none.setLines(List.of());
    recipes.add(none);
    plates.put("menu:chai", new long[] {0, 100});

    Suggestion s = list().get(0);

    assertThat(s.getPlates()).isEqualTo(40);
    assertThat(s.getRecipeCount()).isEqualTo(1);
  }

  @Test
  void anExtraOnAPlateCountsItsPlates() {
    count("c1", 20, "potato", 5000);
    count("c2", 2, "potato", 1000);
    recipe(THIN, 40, "potato", 200);
    expected.put("potato", new long[] {0, 8000});
    sold("menu:pizza@half~crust=thin", 40, 19);

    assertThat(list()).singleElement().satisfies(s -> assertThat(s.getPlates()).isEqualTo(40));
  }

  @Test
  void aRecipeChangedAfterTheFirstSaleBlocksTheIngredient() {
    halfUsedPotato();
    recipes.get(0).setUpdatedAt(NOW.minus(Duration.ofDays(10))); // first sale 19 days ago

    assertThat(list()).isEmpty();
  }

  @Test
  void aChangeBeforeTheFirstSaleIsIgnored() {
    halfUsedPotato();
    recipes.get(0).setUpdatedAt(NOW.minus(Duration.ofDays(19).plusHours(1))); // after the count, before the sale

    assertThat(list()).hasSize(1);
  }

  @Test
  void aWindowBeforeTheFirstRecipeGivesNothing() {
    halfUsedPotato();
    firstRecipeAt = NOW.minus(Duration.ofDays(15)); // after the opening count

    assertThat(list()).isEmpty();
  }

  @Test
  void ignoredLineIsHiddenUntilANewerCount() {
    halfUsedPotato();
    CafeRecipeSuggestionMark ignored = new CafeRecipeSuggestionMark();
    ignored.setId(CafeRecipeSuggestionMark.idOf(SHOP, "c2", HALF, "potato"));
    ignored.setTarget(HALF);
    ignored.setAction(CafeRecipeSuggestionMark.Action.IGNORED);
    marks.add(ignored);

    assertThat(list()).isEmpty();

    // a newer count: the window is now c2..c3 and the old mark no longer matches
    count("c3", 1, "potato", 200);
    expected.put("potato", new long[] {0, 1600, 0});
    plates.put(HALF, new long[] {0, 40, 0});
    firstSale.put(HALF, new Instant[] {null, NOW.minus(Duration.ofHours(36)), null});
    assertThat(list()).singleElement().satisfies(s -> assertThat(s.getClosingCountId()).isEqualTo("c3"));
  }

  @Test
  void aRecipeEditedAfterTheCountIsHiddenUnlessAccepted() {
    halfUsedPotato();
    CafeRecipe half = recipes.get(0);
    addLine(half, "cheese", 80);
    half.setUpdatedAt(NOW.minus(Duration.ofDays(1))); // after the closing count

    assertThat(list()).isEmpty();

    // the same change made by accepting the cheese line of this window: potato still shown
    CafeRecipeSuggestionMark accepted = new CafeRecipeSuggestionMark();
    accepted.setId(CafeRecipeSuggestionMark.idOf(SHOP, "c2", HALF, "cheese"));
    accepted.setTarget(HALF);
    accepted.setAction(CafeRecipeSuggestionMark.Action.ACCEPTED);
    accepted.setRecipeUpdatedAt(half.getUpdatedAt());
    marks.add(accepted);
    assertThat(list()).hasSize(1);
  }

  @Test
  void usesTheLatestTwoCountsOfThatIngredient() {
    count("c0", 40, "potato", 9000);
    halfUsedPotato();
    // a count of something else in between does not end potato's window
    count("cx", 10, "onion", 50);
    counts.sort((a, b) -> a.getCountedAt().compareTo(b.getCountedAt()));
    // buckets: 0 after c2, 1 [cx, c2), 2 [c1, cx), 3 [c0, c1)
    expected.put("potato", new long[] {0, 4000, 4000, 99999});
    plates.put(HALF, new long[] {0, 20, 20, 999});
    firstSale.put(HALF, new Instant[] {null, NOW.minus(Duration.ofDays(9)), NOW.minus(Duration.ofDays(19)), null});
    unknownUse = new long[] {0, 0, 0, 7};

    Suggestion s = list().get(0);

    assertThat(s.getOpeningCountId()).isEqualTo("c1");
    assertThat(s.getExpected()).isEqualTo(8000);
    assertThat(s.getPlates()).isEqualTo(40);
  }

  @Test
  void acceptWritesOnlyThatLineOfThatRecipe() {
    halfUsedPotato();
    addLine(recipes.get(0), "cheese", 80);

    service.accept(SHOP, OWNER, action("c2", HALF, "potato"));

    ArgumentCaptor<SaveCafeRecipeRequest> saved = ArgumentCaptor.forClass(SaveCafeRecipeRequest.class);
    verify(recipeService).save(eq(SHOP), eq(OWNER), saved.capture());
    assertThat(saved.getValue().getTarget()).isEqualTo(HALF);
    assertThat(saved.getValue().getLines()).extracting(l -> l.getProductId() + "=" + l.getQuantity())
        .containsExactly("potato=100", "cheese=80");
  }

  @Test
  void acceptStoresTheMarkWithTheSavedTime() {
    halfUsedPotato();

    service.accept(SHOP, OWNER, action("c2", HALF, "potato"));

    ArgumentCaptor<CafeRecipeSuggestionMark> mark = ArgumentCaptor.forClass(CafeRecipeSuggestionMark.class);
    verify(reads).saveMark(mark.capture());
    assertThat(mark.getValue().getId()).isEqualTo(SHOP + "|c2|" + HALF + "|potato");
    assertThat(mark.getValue().getAction()).isEqualTo(CafeRecipeSuggestionMark.Action.ACCEPTED);
    assertThat(mark.getValue().getSuggested()).isEqualTo(100);
    assertThat(mark.getValue().getRecipeUpdatedAt()).isEqualTo(recipes.get(0).getUpdatedAt());
  }

  @Test
  void acceptOfALineNoLongerShownIsRefused() {
    halfUsedPotato();

    assertThatThrownBy(() -> service.accept(SHOP, OWNER, action("c1", HALF, "potato")))
        .isInstanceOf(ValidationException.class).hasMessageContaining("no longer shown");
    assertThatThrownBy(() -> service.accept(SHOP, OWNER, action("c2", FULL, "potato")))
        .isInstanceOf(ValidationException.class);
    verify(recipeService, never()).save(any(), any(), any());
    verify(reads, never()).saveMark(any());
  }

  @Test
  void ignoreStoresAMarkAndChangesNoRecipe() {
    CafeStockCount c2 = count("c2", 2, "potato", 1000);
    when(reads.count(SHOP, "c2")).thenReturn(c2);

    service.ignore(SHOP, OWNER, action(" c2 ", HALF, "potato"));

    ArgumentCaptor<CafeRecipeSuggestionMark> mark = ArgumentCaptor.forClass(CafeRecipeSuggestionMark.class);
    verify(reads).saveMark(mark.capture());
    assertThat(mark.getValue().getId()).isEqualTo(SHOP + "|c2|" + HALF + "|potato");
    assertThat(mark.getValue().getAction()).isEqualTo(CafeRecipeSuggestionMark.Action.IGNORED);
    verifyNoInteractions(recipeService);
  }

  @Test
  void aStaleIgnoreLeavesAnAcceptInPlace() {
    CafeStockCount c2 = count("c2", 2, "potato", 1000);
    when(reads.count(SHOP, "c2")).thenReturn(c2);
    CafeRecipeSuggestionMark accepted = new CafeRecipeSuggestionMark();
    accepted.setId(CafeRecipeSuggestionMark.idOf(SHOP, "c2", HALF, "potato"));
    accepted.setAction(CafeRecipeSuggestionMark.Action.ACCEPTED);
    accepted.setRecipeUpdatedAt(NOW);
    when(reads.mark(accepted.getId())).thenReturn(accepted);

    service.ignore(SHOP, OWNER, action("c2", HALF, "potato"));

    verify(reads, never()).saveMark(any());
  }

  @Test
  void ignoreOfAnotherShopsCountIsNotFound() {
    assertThatThrownBy(() -> service.ignore(SHOP, OWNER, action("other-shop-count", HALF, "potato")))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(reads, never()).saveMark(any());
  }

  @Test
  void badBodyIsRefused() {
    assertThatThrownBy(() -> service.accept(SHOP, OWNER, null)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.ignore(SHOP, OWNER, action("c2", " ", "potato")))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void amountsAreWholeBaseUnits() {
    halfUsedPotato();
    recipes.get(0).getLines().get(0).setQuantity(7); // small amount: whole grams

    assertThat(list().get(0).getLines().get(0).getSuggested()).isEqualTo(4); // 3.5 -> 4
  }
}
