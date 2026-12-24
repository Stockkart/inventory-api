package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.pluginengine.menu.MenuDirectLinks;
import com.inventory.pluginengine.menu.MenuItem;
import com.inventory.pluginengine.menu.MenuSection;
import com.inventory.pluginengine.menu.ShopMenu;
import com.inventory.pluginengine.ref.SellableRef;
import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeRecipeCutoff;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.CafeRecipeRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.ShopMenuRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.SaveCafeRecipeRequest;
import com.inventory.product.rest.dto.response.CafeRecipeListResponse;
import com.inventory.product.rest.dto.response.CafeRecipeResponse;
import com.inventory.product.service.vertical.CafeRecipeTargets.Target;
import com.inventory.user.api.ShopPermissions;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * A cafe's recipes: what each dish portion and extra option uses, for the owner, a manager or an
 * admin only (the rule {@code RbacService.requireStockCorrectionApproval} uses). Selling takes
 * the recipe's estimate off stock in {@link CafeRecipeDeduction}.
 */
@Slf4j
@Service
public class CafeRecipeService {

  static final String MISSING = "MISSING";
  static final String NO_INGREDIENTS = "NO_INGREDIENTS";
  static final String SET = "SET";
  private static final int MAX_LINES = 50;
  /** 1,000 kg / 1,000 L / a million pieces per plate: anything above is a typo. */
  static final int MAX_QUANTITY = 1_000_000;

  private final CafeRecipeRepository recipes;
  private final ShopRepository shops;
  private final ShopMenuRepository menus;
  private final ProductRepository products;
  private final MongoTemplate mongoTemplate;
  private final ShopPermissions permissions;

  public CafeRecipeService(
      CafeRecipeRepository recipes,
      ShopRepository shops,
      ShopMenuRepository menus,
      ProductRepository products,
      MongoTemplate mongoTemplate,
      ShopPermissions permissions) {
    this.recipes = recipes;
    this.shops = shops;
    this.menus = menus;
    this.products = products;
    this.mongoTemplate = mongoTemplate;
    this.permissions = permissions;
  }

  /** Every dish portion and extra option in menu order; {@code missingOnly} keeps those with no recipe. */
  public CafeRecipeListResponse list(String shopId, String userId, boolean missingOnly) {
    requireManager(shopId, userId);
    List<Target> targets = CafeRecipeTargets.of(loadMenu(shopId));
    Map<String, CafeRecipe> byTarget = recipes.findByShopId(shopId).stream()
        .collect(Collectors.toMap(CafeRecipe::getTarget, Function.identity(), (a, b) -> a));
    Set<String> productIds = new LinkedHashSet<>();
    for (Target t : targets) {
      CafeRecipe r = byTarget.get(t.target());
      if (r != null && r.getLines() != null) {
        r.getLines().forEach(l -> productIds.add(l.getProductId()));
      }
    }
    Map<String, Product> named = productsById(shopId, productIds);
    List<CafeRecipeResponse> entries = new ArrayList<>();
    int missing = 0;
    for (Target t : targets) {
      CafeRecipeResponse entry = toResponse(t, byTarget.get(t.target()), named);
      if (MISSING.equals(entry.getStatus())) {
        missing++;
      } else if (missingOnly) {
        continue;
      }
      entries.add(entry);
    }
    CafeRecipeListResponse out = new CafeRecipeListResponse();
    out.setEntries(entries);
    out.setMissingCount(missing);
    return out;
  }

  /** Replaces the recipe of one target. The shop's first save also stores its cutoff, once. */
  public CafeRecipeResponse save(String shopId, String userId, SaveCafeRecipeRequest request) {
    requireManager(shopId, userId);
    if (request == null || !StringUtils.hasText(request.getTarget())) {
      throw new ValidationException("Choose the dish portion or extra this recipe is for");
    }
    String targetText = request.getTarget().trim();
    ShopMenu menu = loadMenu(shopId);
    Target target = CafeRecipeTargets.of(menu).stream()
        .filter(t -> t.target().equals(targetText))
        .findFirst()
        .orElseThrow(() -> unknownTarget(menu, targetText));

    List<CafeRecipe.Line> lines = new ArrayList<>();
    Map<String, Product> named = Map.of();
    List<SaveCafeRecipeRequest.Line> requested = request.getLines() == null ? List.of() : request.getLines();
    if (request.isNoIngredients()) {
      if (!requested.isEmpty()) {
        throw new ValidationException("\"No ingredients to track\" cannot list ingredients; remove them or untick it");
      }
    } else {
      if (requested.isEmpty()) {
        throw new ValidationException("Add at least one ingredient, or mark it \"No ingredients to track\"");
      }
      if (requested.size() > MAX_LINES) {
        throw new ValidationException("A recipe can have at most " + MAX_LINES + " ingredients");
      }
      Set<String> seen = new LinkedHashSet<>();
      for (SaveCafeRecipeRequest.Line line : requested) {
        if (line == null || !StringUtils.hasText(line.getProductId())) {
          throw new ValidationException("Every recipe line needs an ingredient");
        }
        String productId = line.getProductId().trim();
        if (!seen.add(productId)) {
          throw new ValidationException("An ingredient is listed twice; keep one line and add the amounts");
        }
        CafeRecipe.Line stored = new CafeRecipe.Line();
        stored.setProductId(productId);
        stored.setQuantity(wholeQuantity(line.getQuantity()));
        lines.add(stored);
      }
      named = productsById(shopId, seen);
      for (CafeRecipe.Line line : lines) {
        Product p = named.get(line.getProductId());
        if (p == null) {
          throw new ValidationException("An ingredient was not found in this shop. Reload and pick it again.");
        }
        if (!RecipeUnits.allows(p.getBaseUnit())) {
          throw new ValidationException(p.getName() + " is counted in " + p.getBaseUnit()
              + ". Recipes need ingredients counted in g / ml / pcs: register it again in g / ml / pcs"
              + " (you can still buy it in kg or L as a pack of 1000).");
        }
      }
    }

    Instant now = Instant.now();
    String id = CafeRecipe.idOf(shopId, target.target());
    CafeRecipe recipe = recipes.findById(id).orElseGet(CafeRecipe::new);
    if (recipe.getCreatedAt() == null) {
      recipe.setCreatedAt(now);
    }
    recipe.setId(id);
    recipe.setShopId(shopId);
    recipe.setTarget(target.target());
    recipe.setNoIngredients(request.isNoIngredients());
    recipe.setLines(lines);
    recipe.setUpdatedAt(now);
    recipe.setUpdatedBy(userId);
    CafeRecipe saved = recipes.save(recipe);
    // insert-only: the first recipe's time, kept even if that recipe is later deleted or replaced
    mongoTemplate.upsert(
        Query.query(Criteria.where("_id").is(shopId)),
        new Update().setOnInsert("shopId", shopId).setOnInsert("firstRecipeAt", now),
        CafeRecipeCutoff.class);
    log.info("Saved recipe {} for shop {} ({} lines)", target.target(), shopId, lines.size());
    return toResponse(target, saved, named);
  }

  /** Removes one target's recipe; the shop's cutoff stays. */
  public void delete(String shopId, String userId, String target) {
    requireManager(shopId, userId);
    if (!StringUtils.hasText(target)) {
      throw new ValidationException("Choose the recipe to remove");
    }
    recipes.deleteById(CafeRecipe.idOf(shopId, target.trim()));
  }

  private void requireManager(String shopId, String userId) {
    if (!StringUtils.hasText(shopId) || !StringUtils.hasText(userId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated or shop not found");
    }
    if (!permissions.hasManagerAccess(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, "Only the owner or a manager can see or change recipes");
    }
  }

  private ShopMenu loadMenu(String shopId) {
    Shop shop = shops.findById(shopId).orElse(null);
    ShopMenu menu = new ShopMenu();
    if (shop == null || !StringUtils.hasText(shop.getVerticalId())) {
      return menu;
    }
    menus.findByShopIdAndVerticalId(shopId, shop.getVerticalId()).ifPresent(doc -> {
      menu.setSections(doc.getSections());
      menu.setExtraGroups(doc.getExtraGroups());
    });
    return menu;
  }

  private Map<String, Product> productsById(String shopId, Collection<String> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    Map<String, Product> out = new HashMap<>();
    for (Product p : products.findAllByShopIdAndIdIn(shopId, ids)) {
      if (p != null && shopId.equals(p.getShopId())) {
        out.put(p.getId(), p);
      }
    }
    return out;
  }

  private static int wholeQuantity(BigDecimal quantity) {
    if (quantity == null || quantity.signum() <= 0 || quantity.stripTrailingZeros().scale() > 0) {
      throw new ValidationException("Each amount must be a whole number above 0 (in g, ml or pcs)");
    }
    try {
      int whole = quantity.intValueExact();
      if (whole > MAX_QUANTITY) {
        throw new ValidationException("An amount can be at most 1,000,000 (g, ml or pcs) per plate");
      }
      return whole;
    } catch (ArithmeticException e) {
      throw new ValidationException("Each amount must be a whole number above 0 (in g, ml or pcs)");
    }
  }

  private static ValidationException unknownTarget(ShopMenu menu, String target) {
    SellableRef ref = SellableRef.parseLenient(target);
    if (ref != null && SellableRef.KIND_MENU.equals(ref.kind()) && ref.variant() == null && menu.getSections() != null) {
      for (MenuSection section : menu.getSections()) {
        if (section == null || section.getItems() == null) {
          continue;
        }
        for (MenuItem item : section.getItems()) {
          if (item == null || !ref.id().equals(item.getId())) {
            continue;
          }
          if (MenuDirectLinks.isDirect(item)) {
            return new ValidationException(item.getName() + " is a stock item; it takes its own stock, so it has no recipe");
          }
          return new ValidationException(item.getName() + " has portions: write a recipe for each portion");
        }
      }
    }
    return new ValidationException("This dish or extra is not on the menu. Reload the menu.");
  }

  private static CafeRecipeResponse toResponse(Target t, CafeRecipe recipe, Map<String, Product> named) {
    CafeRecipeResponse out = new CafeRecipeResponse();
    out.setTarget(t.target());
    out.setKind(t.kind().name());
    out.setDishName(t.dishName());
    out.setPortionName(t.portionName());
    out.setGroupName(t.groupName());
    out.setOptionName(t.optionName());
    List<CafeRecipeResponse.Line> lines = new ArrayList<>();
    if (recipe == null) {
      out.setStatus(MISSING);
    } else {
      out.setNoIngredients(recipe.isNoIngredients());
      out.setStatus(recipe.isNoIngredients() ? NO_INGREDIENTS : SET);
      if (recipe.getLines() != null) {
        for (CafeRecipe.Line l : recipe.getLines()) {
          Product p = named.get(l.getProductId());
          CafeRecipeResponse.Line line = new CafeRecipeResponse.Line();
          line.setProductId(l.getProductId());
          line.setName(p == null ? null : p.getName());
          line.setBaseUnit(p == null ? null : p.getBaseUnit());
          line.setQuantity(l.getQuantity());
          lines.add(line);
        }
      }
    }
    out.setLines(lines);
    return out;
  }
}
