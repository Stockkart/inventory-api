package com.inventory.product.service.vertical;

import com.inventory.common.exception.ResourceNotFoundException;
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
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Marks dishes available or sold out. Saving the menu is for the owner and managers; a cashier
 * mid-shift still has to be able to say the paneer ran out, and this changes that one flag and
 * nothing else. It is a single atomic update (array filters), so two cashiers marking different
 * dishes at once cannot overwrite each other the way a whole-menu save would.
 */
@Service
public class ShopMenuAvailabilityService {

  private static final int MAX_CHANGES = 200;

  private final MongoTemplate mongoTemplate;
  private final ShopMenuRepository shopMenuRepository;
  private final ShopRepository shopRepository;
  private final ShopValidator shopValidator;
  private final ShopPermissions permissions;

  public ShopMenuAvailabilityService(
      MongoTemplate mongoTemplate,
      ShopMenuRepository shopMenuRepository,
      ShopRepository shopRepository,
      ShopValidator shopValidator,
      ShopPermissions permissions) {
    this.mongoTemplate = mongoTemplate;
    this.shopMenuRepository = shopMenuRepository;
    this.shopRepository = shopRepository;
    this.shopValidator = shopValidator;
    this.permissions = permissions;
  }

  public MenuAvailabilityResponse setAvailability(
      String shopId, String userId, MenuAvailabilityRequest request) {
    shopValidator.validateShopAccess(permissions.hasAccess(shopId, userId));
    List<MenuAvailabilityRequest.Change> changes = request == null ? null : request.getItems();
    if (changes == null || changes.isEmpty() || changes.size() > MAX_CHANGES) {
      throw new ValidationException("Choose between 1 and " + MAX_CHANGES + " dishes");
    }
    Shop shop =
        shopRepository
            .findById(shopId)
            .orElseThrow(() -> new ResourceNotFoundException("Shop", "shopId", shopId));
    ShopMenuDocument doc =
        shopMenuRepository
            .findByShopIdAndVerticalId(shopId, shop.getVerticalId())
            .orElseThrow(() -> new ValidationException("This shop has no menu yet"));

    Set<String> onMenu = new HashSet<>();
    for (MenuSection section : doc.getSections() == null ? List.<MenuSection>of() : doc.getSections()) {
      for (MenuItem item : section.getItems() == null ? List.<MenuItem>of() : section.getItems()) {
        if (item != null && item.getId() != null) {
          onMenu.add(item.getId());
        }
      }
    }
    Update update = new Update();
    Set<String> named = new HashSet<>();
    int n = 0;
    for (MenuAvailabilityRequest.Change change : changes) {
      if (change == null
          || !StringUtils.hasText(change.getId())
          || change.getAvailable() == null
          || !onMenu.contains(change.getId().trim())) {
        throw new ValidationException(
            "That dish is not on the menu any more; reload the menu");
      }
      String id = change.getId().trim();
      if (!named.add(id)) {
        throw new ValidationException("Each dish can be changed once per request");
      }
      // A section filter as well as an item filter: a section with no items list (hand-edited
      // data) is skipped instead of failing the whole update.
      String section = "s" + n;
      String item = "a" + n;
      n++;
      update.set(
          "sections.$[" + section + "].items.$[" + item + "].available", change.getAvailable());
      update.filterArray(Criteria.where(section + ".items.id").is(id));
      update.filterArray(Criteria.where(item + ".id").is(id));
    }
    update.inc("revision", 1).set("updatedAt", Instant.now()).set("updatedBy", userId);
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(doc.getId())), update, ShopMenuDocument.class);

    int stored = doc.getRevision() == null ? 0 : doc.getRevision();
    return new MenuAvailabilityResponse(stored + 1);
  }
}
