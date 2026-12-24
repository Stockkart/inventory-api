package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.menu.ShopMenu;
import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeRecipeCutoff;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.ShopMenuDocument;
import com.inventory.product.domain.repository.CafeRecipeRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.SaveCafeRecipeRequest;
import com.inventory.product.rest.dto.response.CafeRecipeListResponse;
import com.inventory.product.rest.dto.response.CafeRecipeResponse;
import com.inventory.user.api.ShopPermissions;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CafeRecipeServiceTest {

  private static final String SHOP = "shop-1";
  private static final String OWNER = "owner-1";
  private static final String CASHIER = "cashier-1";

  @Mock private CafeRecipeRepository recipes;
  @Mock private ShopRepository shops;
  @Mock private ShopMenuRepository menus;
  @Mock private ProductRepository products;
  @Mock private MongoTemplate mongoTemplate;
  @Mock private ShopPermissions permissions;
  @InjectMocks private CafeRecipeService service;

  @BeforeEach
  void setUp() {
    when(permissions.hasManagerAccess(SHOP, OWNER)).thenReturn(true);
    when(permissions.hasManagerAccess(SHOP, CASHIER)).thenReturn(false);
    Shop shop = new Shop();
    shop.setShopId(SHOP);
    shop.setVerticalId("cafe");
    when(shops.findById(SHOP)).thenReturn(Optional.of(shop));
    ShopMenu menu = CafeRecipeTargetsTest.menu();
    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setShopId(SHOP);
    doc.setSections(menu.getSections());
    doc.setExtraGroups(menu.getExtraGroups());
    when(menus.findByShopIdAndVerticalId(SHOP, "cafe")).thenReturn(Optional.of(doc));
    when(products.findAllByShopIdAndIdIn(eq(SHOP), any())).thenAnswer(inv -> {
      List<Product> out = new ArrayList<>();
      for (Object id : (Iterable<?>) inv.getArgument(1)) {
        switch ((String) id) {
          case "cheese" -> out.add(product("cheese", "Cheese", "GMS"));
          case "atta" -> out.add(product("atta", "Atta", "KGS"));
          case "milk" -> out.add(product("milk", "Milk", "MLT"));
          default -> { }
        }
      }
      return out;
    });
    when(recipes.save(any(CafeRecipe.class))).thenAnswer(inv -> inv.getArgument(0));
  }

  static Product product(String id, String name, String unit) {
    Product p = new Product();
    p.setId(id);
    p.setShopId(SHOP);
    p.setName(name);
    p.setBaseUnit(unit);
    return p;
  }

  static SaveCafeRecipeRequest request(String target, Object... productQty) {
    SaveCafeRecipeRequest r = new SaveCafeRecipeRequest();
    r.setTarget(target);
    List<SaveCafeRecipeRequest.Line> lines = new ArrayList<>();
    for (int i = 0; i < productQty.length; i += 2) {
      SaveCafeRecipeRequest.Line l = new SaveCafeRecipeRequest.Line();
      l.setProductId((String) productQty[i]);
      l.setQuantity(new BigDecimal(productQty[i + 1].toString()));
      lines.add(l);
    }
    r.setLines(lines);
    return r;
  }

  static CafeRecipe stored(String target, boolean noIngredients, String productId, int qty) {
    CafeRecipe r = new CafeRecipe();
    r.setId(CafeRecipe.idOf(SHOP, target));
    r.setShopId(SHOP);
    r.setTarget(target);
    r.setNoIngredients(noIngredients);
    if (productId != null) {
      CafeRecipe.Line l = new CafeRecipe.Line();
      l.setProductId(productId);
      l.setQuantity(qty);
      r.setLines(List.of(l));
    } else {
      r.setLines(List.of());
    }
    return r;
  }

  private String refusal(Runnable call) {
    return assertThrows(ValidationException.class, call::run).getMessage();
  }

  @Test
  void aCashierIsRefusedEverywhere() {
    for (Runnable call : List.<Runnable>of(
        () -> service.list(SHOP, CASHIER, false),
        () -> service.save(SHOP, CASHIER, request("menu:chai", "milk", 100)),
        () -> service.delete(SHOP, CASHIER, "menu:chai"))) {
      BaseException e = assertThrows(BaseException.class, call::run);
      assertEquals(ErrorCode.ACCESS_DENIED, e.getErrorCode());
    }
    verifyNoInteractions(recipes, menus, products, mongoTemplate);
  }

  @Test
  void saveStoresOneRecipePerTarget() {
    CafeRecipeResponse saved = service.save(SHOP, OWNER, request("menu:pizza@half", "cheese", 120));

    ArgumentCaptor<CafeRecipe> captor = ArgumentCaptor.forClass(CafeRecipe.class);
    verify(recipes).save(captor.capture());
    CafeRecipe r = captor.getValue();
    assertEquals("shop-1|menu:pizza@half", r.getId());
    assertEquals(SHOP, r.getShopId());
    assertEquals(120, r.getLines().get(0).getQuantity());
    assertEquals("Cheese", saved.getLines().get(0).getName());
    assertEquals("SET", saved.getStatus());
  }

  @Test
  void anExtraOptionTakesARecipe() {
    service.save(SHOP, OWNER, request("extra:crust=thin", "cheese", 10));
    verify(recipes).save(any(CafeRecipe.class));
  }

  @Test
  void aTargetNotOnTheMenuIsRefused() {
    assertTrue(refusal(() -> service.save(SHOP, OWNER, request("menu:gone", "cheese", 1))).contains("not on the menu"));
    assertTrue(refusal(() -> service.save(SHOP, OWNER, request("extra:crust=thick", "cheese", 1))).contains("not on the menu"));
    verify(recipes, never()).save(any());
  }

  @Test
  void aDishWithPortionsNeedsAPortion() {
    assertTrue(refusal(() -> service.save(SHOP, OWNER, request("menu:pizza", "cheese", 1))).contains("portion"));
  }

  @Test
  void aDirectStockItemIsRefused() {
    assertTrue(refusal(() -> service.save(SHOP, OWNER, request("menu:cola", "cheese", 1))).contains("stock item"));
  }

  @Test
  void anIngredientInKilosIsRefusedWithTheFix() {
    String message = refusal(() -> service.save(SHOP, OWNER, request("menu:chai", "atta", 1)));
    assertTrue(message.contains("Atta"), message);
    assertTrue(message.contains("g / ml / pcs"), message);
    verify(recipes, never()).save(any());
  }

  @Test
  void anotherShopsProductIsRefused() {
    assertTrue(refusal(() -> service.save(SHOP, OWNER, request("menu:chai", "other-shop-sugar", 5))).contains("not found"));
    verify(products).findAllByShopIdAndIdIn(eq(SHOP), any());
  }

  @Test
  void quantityMustBeAWholeNumberAboveZero() {
    for (String qty : new String[] {"0", "-5", "1.5"}) {
      assertTrue(refusal(() -> service.save(SHOP, OWNER, request("menu:chai", "milk", qty))).contains("whole number"), qty);
    }
    service.save(SHOP, OWNER, request("menu:chai", "milk", "100.0"));
  }

  @Test
  void anAmountAboveTheCapIsRefused() {
    String message = refusal(() -> service.save(SHOP, OWNER, request("menu:chai", "milk", "1000001")));
    assertTrue(message.contains("1,000,000"), message);
    service.save(SHOP, OWNER, request("menu:chai", "milk", "1000000"));
  }

  @Test
  void aProductTwiceIsRefused() {
    assertTrue(refusal(() -> service.save(SHOP, OWNER, request("menu:chai", "milk", 1, "milk", 2))).contains("twice"));
  }

  @Test
  void noIngredientsMeansNoLines() {
    SaveCafeRecipeRequest none = request("extra:crust=thin");
    none.setNoIngredients(true);
    CafeRecipeResponse saved = service.save(SHOP, OWNER, none);
    assertEquals("NO_INGREDIENTS", saved.getStatus());

    SaveCafeRecipeRequest both = request("extra:crust=thin", "cheese", 5);
    both.setNoIngredients(true);
    refusal(() -> service.save(SHOP, OWNER, both));
    assertTrue(refusal(() -> service.save(SHOP, OWNER, request("menu:chai"))).contains("ingredient"));
  }

  @Test
  void firstSaveStoresTheCutoffOnce() {
    service.save(SHOP, OWNER, request("menu:chai", "milk", 100));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).upsert(query.capture(), update.capture(), eq(CafeRecipeCutoff.class));
    assertEquals(SHOP, query.getValue().getQueryObject().get("_id"));
    // only ever set on insert, so a later save never moves it
    assertTrue(update.getValue().getUpdateObject().containsKey("$setOnInsert"));
    assertEquals(1, update.getValue().getUpdateObject().size());
  }

  @Test
  void deletingTheFirstRecipeKeepsTheCutoff() {
    service.delete(SHOP, OWNER, "menu:chai");

    verify(recipes).deleteById("shop-1|menu:chai");
    verify(mongoTemplate, never()).remove(any(Query.class), eq(CafeRecipeCutoff.class));
    verify(mongoTemplate, never()).upsert(any(Query.class), any(Update.class), eq(CafeRecipeCutoff.class));
    verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(CafeRecipeCutoff.class));
  }

  @Test
  void listShowsMissingAndNoIngredientsAndSet() {
    when(recipes.findByShopId(SHOP)).thenReturn(List.of(
        stored("menu:pizza@half", false, "cheese", 120),
        stored("extra:crust=thin", true, null, 0)));

    CafeRecipeListResponse list = service.list(SHOP, OWNER, false);

    assertEquals(4, list.getEntries().size());
    assertEquals(2, list.getMissingCount());
    CafeRecipeResponse half = list.getEntries().get(0);
    assertEquals("SET", half.getStatus());
    assertEquals("Cheese", half.getLines().get(0).getName());
    assertEquals("GMS", half.getLines().get(0).getBaseUnit());
    assertEquals("MISSING", list.getEntries().get(1).getStatus());
    assertEquals("NO_INGREDIENTS", list.getEntries().get(3).getStatus());
    assertNull(list.getEntries().get(3).getDishName());
  }

  @Test
  void missingFilterListsOnlyMissing() {
    when(recipes.findByShopId(SHOP)).thenReturn(List.of(stored("menu:pizza@half", false, "cheese", 120)));

    CafeRecipeListResponse list = service.list(SHOP, OWNER, true);

    assertEquals(List.of("menu:pizza@full", "menu:chai", "extra:crust=thin"),
        list.getEntries().stream().map(CafeRecipeResponse::getTarget).toList());
    assertEquals(3, list.getMissingCount());
  }

  @Test
  void listReadsEachCollectionOnce() {
    when(recipes.findByShopId(SHOP)).thenReturn(List.of(stored("menu:pizza@half", false, "cheese", 120),
        stored("menu:chai", false, "milk", 100)));

    service.list(SHOP, OWNER, false);

    verify(shops, times(1)).findById(SHOP);
    verify(menus, times(1)).findByShopIdAndVerticalId(anyString(), anyString());
    verify(recipes, times(1)).findByShopId(SHOP);
    verify(products, times(1)).findAllByShopIdAndIdIn(eq(SHOP), any());
  }
}
