package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeStockCount;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.user.api.ShopPermissions;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

class CafeStockCountServiceReportTest {

  static final String SHOP = "shop-1";
  static final String OWNER = "owner-1";

  private MongoTemplate mongo;
  private CafeStockCountService service;

  @BeforeEach
  void setUp() {
    mongo = mock(MongoTemplate.class);
    ShopPermissions permissions = mock(ShopPermissions.class);
    when(permissions.hasManagerAccess(SHOP, OWNER)).thenReturn(true);
    ShopRepository shops = mock(ShopRepository.class);
    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shops.findById(SHOP)).thenReturn(Optional.of(shop));
    service = new CafeStockCountService(mongo, mock(MongoTx.class), permissions, mock(CafeRecipeDeduction.class), shops);
  }

  static CafeStockCount count(String id, String at) {
    CafeStockCount c = new CafeStockCount();
    c.setId(id);
    c.setShopId(SHOP);
    c.setCountedAt(Instant.parse(at));
    c.setLines(List.of());
    return c;
  }

  @Test
  void aCashierCannotSeeTheReport() {
    BaseException e = assertThrows(BaseException.class, () -> service.report(SHOP, "cashier", "a", "b"));
    assertEquals(ErrorCode.ACCESS_DENIED, e.getErrorCode());
    verifyNoInteractions(mongo);
  }

  @Test
  void theClosingCountMustBeAfterTheOpening() {
    when(mongo.find(any(Query.class), eq(CafeStockCount.class))).thenReturn(List.of(
        count("a", "2026-12-20T10:00:00Z"), count("b", "2026-12-10T10:00:00Z")));
    assertThrows(ValidationException.class, () -> service.report(SHOP, OWNER, "a", "b"));
  }

  @Test
  void anotherShopsCountIsNotFound() {
    when(mongo.find(any(Query.class), eq(CafeStockCount.class))).thenAnswer(inv -> {
      Document q = ((Query) inv.getArgument(0)).getQueryObject();
      assertEquals(SHOP, q.get("shopId"));
      return List.of(count("a", "2026-12-10T10:00:00Z")); // "b" belongs to another shop
    });
    assertThrows(ResourceNotFoundException.class, () -> service.report(SHOP, OWNER, "a", "b"));
  }
}
