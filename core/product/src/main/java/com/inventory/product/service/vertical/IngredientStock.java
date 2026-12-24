package com.inventory.product.service.vertical;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.repository.ShopRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.regex.Pattern;
import org.bson.types.Decimal128;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.util.StringUtils;

/**
 * The one way recipe use, throw-away and counts change an ingredient lot, and the checks they
 * share. Stock only: {@code currentBaseCount} and {@code currentCount} move; sold and received
 * counts, cost and the books do not. Which lot is chosen is {@link IngredientLots}.
 */
final class IngredientStock {

  private static final String VERTICAL_ID = "cafe";
  private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");

  /** The most one waste entry or counted amount may hold (base units). */
  static final int MAX_QUANTITY = 100_000_000;

  private IngredientStock() {}

  /** Throw away and counts skip stock approval, which is allowed for cafes only: refuses any other shop. */
  static void requireCafe(ShopRepository shops, String shopId) {
    boolean cafe = shops.findById(shopId)
        .map(shop -> VERTICAL_ID.equalsIgnoreCase(shop.getVerticalId()))
        .orElse(false);
    if (!cafe) {
      throw new ValidationException("This shop's vertical does not support throw away or stock counts");
    }
  }

  /**
   * Adds {@code delta} base units to one lot of the shop ({@code currentCount} by {@code delta /
   * factor} when the lot has one). A take is guarded so the lot never goes below 0; a lot that
   * changed since it was read throws, so the surrounding transaction rolls back.
   */
  static void change(MongoTemplate mongo, String shopId, Inventory lot, int delta, int factor, String what) {
    Criteria where = Criteria.where("_id").is(lot.getId()).and("shopId").is(shopId);
    if (delta < 0) {
      where = where.and("currentBaseCount").gte(-delta);
    } else {
      long after = (long) (lot.getCurrentBaseCount() == null ? 0 : lot.getCurrentBaseCount()) + delta;
      if (after > Integer.MAX_VALUE) {
        throw new ValidationException("That is more stock than one lot can hold. Check the amount and count again.");
      }
      where = where.and("currentBaseCount").lte(Integer.MAX_VALUE - delta); // never overflow the int32 count
    }
    Update update = new Update().inc("currentBaseCount", delta);
    if (lot.getCurrentCount() != null) {
      BigDecimal display = BigDecimal.valueOf(delta)
          .divide(BigDecimal.valueOf(Math.max(1, factor)), 4, RoundingMode.HALF_UP);
      update.inc("currentCount", new Decimal128(display));
    }
    if (mongo.updateFirst(Query.query(where), update, Inventory.class).getMatchedCount() != 1) {
      throw new IllegalStateException("Lot " + lot.getId() + " changed while saving " + what);
    }
  }

  /** Base units per display unit of the product (1 when it has no pack factor). */
  static int factor(Product product) {
    return product != null && product.getUnitConversions() != null && product.getUnitConversions().getFactor() != null
        && product.getUnitConversions().getFactor() > 0 ? product.getUnitConversions().getFactor() : 1;
  }

  /** Base units on the shelf: positive {@code currentBaseCount} only (legacy lots without one count as empty). */
  static long stock(List<Inventory> lots) {
    long sum = 0;
    for (Inventory lot : lots) {
      if (lot.getCurrentBaseCount() != null && lot.getCurrentBaseCount() > 0) {
        sum += lot.getCurrentBaseCount();
      }
    }
    return sum;
  }

  /** A whole number of base units, from {@code min} to {@link #MAX_QUANTITY}; else refused with {@code message}. */
  static int whole(BigDecimal value, int min, String message) {
    if (value != null && value.compareTo(BigDecimal.valueOf(MAX_QUANTITY)) > 0) {
      throw new ValidationException("Enter at most 100,000,000 (in the ingredient's unit)");
    }
    if (value == null || value.stripTrailingZeros().scale() > 0 || value.compareTo(BigDecimal.valueOf(min)) < 0) {
      throw new ValidationException(message);
    }
    try {
      return value.intValueExact();
    } catch (ArithmeticException e) {
      throw new ValidationException(message);
    }
  }

  /** The client's id for one submit, so a repeat or a double tap writes once. */
  static String requestId(String value) {
    String id = value == null ? "" : value.trim();
    if (!REQUEST_ID.matcher(id).matches()) {
      throw new ValidationException("Reload the page and try again (missing request id)");
    }
    return id;
  }
}
