package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.ShopMenuDocument;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.MenuAvailabilityRequest;
import com.inventory.product.rest.dto.response.MenuAvailabilityResponse;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.api.ShopPermissions;
import com.mongodb.client.result.UpdateResult;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;

/** Any member of the shop may mark a dish available or sold out, and nothing else on the menu. */
class ShopMenuAvailabilityServiceTest {

  private MongoTemplate template;
  private ShopPermissions permissions;
  private ShopMenuAvailabilityService service;

  @BeforeEach
  void setUp() {
    template = mock(MongoTemplate.class);
    permissions = mock(ShopPermissions.class);
    ShopMenuRepository repository = mock(ShopMenuRepository.class);
    ShopRepository shopRepository = mock(ShopRepository.class);
    Shop shop = new Shop();
    shop.setVerticalId("cafe");
    when(shopRepository.findById("shop-1")).thenReturn(Optional.of(shop));
    when(permissions.hasAccess("shop-1", "cashier")).thenReturn(true);

    ShopMenuDocument doc = new ShopMenuDocument();
    doc.setRevision(4);
    doc.setSections(List.of(section(item("naan"), item("tea"))));
    when(repository.findByShopIdAndVerticalId("shop-1", "cafe")).thenReturn(Optional.of(doc));
    when(template.updateFirst(any(Query.class), any(UpdateDefinition.class), eq(ShopMenuDocument.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));

    ShopValidator validator = mock(ShopValidator.class);
    doThrow(new IllegalStateException("no access")).when(validator).validateShopAccess(false);

    service =
        new ShopMenuAvailabilityService(template, repository, shopRepository, validator, permissions);
  }

  @Test
  void aCashierCanMarkADishSoldOut() {
    MenuAvailabilityResponse response =
        service.setAvailability("shop-1", "cashier", request(change("naan", false)));

    assertEquals(5, response.getRevision());
    ArgumentCaptor<UpdateDefinition> update = ArgumentCaptor.forClass(UpdateDefinition.class);
    verify(template).updateFirst(any(Query.class), update.capture(), eq(ShopMenuDocument.class));
    Document set = (Document) update.getValue().getUpdateObject().get("$set");
    assertEquals(Boolean.FALSE, set.get("sections.$[s0].items.$[a0].available"));
    assertEquals(1, ((Document) update.getValue().getUpdateObject().get("$inc")).get("revision"));
    // one filter picks the section holding the dish, one picks the dish inside it
    assertEquals(2, update.getValue().getArrayFilters().size());
  }

  @Test
  void onlyAvailabilityChanges() {
    service.setAvailability("shop-1", "cashier", request(change("naan", true), change("tea", false)));

    ArgumentCaptor<UpdateDefinition> update = ArgumentCaptor.forClass(UpdateDefinition.class);
    verify(template).updateFirst(any(Query.class), update.capture(), eq(ShopMenuDocument.class));
    Document set = (Document) update.getValue().getUpdateObject().get("$set");
    for (String path : set.keySet()) {
      assertTrue(
          path.endsWith(".available") || path.equals("updatedAt") || path.equals("updatedBy"),
          "unexpected field written: " + path);
    }
  }

  @Test
  void aNonMemberIsRefused() {
    assertThrows(
        IllegalStateException.class,
        () -> service.setAvailability("shop-1", "stranger", request(change("naan", false))));
    verify(template, never()).updateFirst(any(Query.class), any(UpdateDefinition.class), any(Class.class));
  }

  @Test
  void aDishThatIsNotOnTheMenuIsRefused() {
    assertThrows(
        ValidationException.class,
        () -> service.setAvailability("shop-1", "cashier", request(change("pizza", false))));
    verify(template, never()).updateFirst(any(Query.class), any(UpdateDefinition.class), any(Class.class));
  }

  @Test
  void theSameDishTwiceIsRefused() {
    assertThrows(
        ValidationException.class,
        () ->
            service.setAvailability(
                "shop-1", "cashier", request(change("naan", false), change("naan", true))));
    verify(template, never()).updateFirst(any(Query.class), any(UpdateDefinition.class), any(Class.class));
  }

  @Test
  void anEmptyListIsRefused() {
    assertThrows(
        ValidationException.class,
        () -> service.setAvailability("shop-1", "cashier", request()));
  }

  private static MenuAvailabilityRequest request(MenuAvailabilityRequest.Change... changes) {
    MenuAvailabilityRequest request = new MenuAvailabilityRequest();
    request.setItems(List.of(changes));
    return request;
  }

  private static MenuAvailabilityRequest.Change change(String id, boolean available) {
    MenuAvailabilityRequest.Change change = new MenuAvailabilityRequest.Change();
    change.setId(id);
    change.setAvailable(available);
    return change;
  }

  private static MenuSection section(MenuItem... items) {
    MenuSection section = new MenuSection();
    section.setTitle("Mains");
    section.setItems(List.of(items));
    return section;
  }

  private static MenuItem item(String id) {
    MenuItem item = new MenuItem();
    item.setId(id);
    item.setName(id);
    item.setAvailable(true);
    return item;
  }
}
