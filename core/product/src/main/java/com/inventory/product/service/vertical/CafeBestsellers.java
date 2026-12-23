package com.inventory.product.service.vertical;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

/**
 * The menu items a shop sells most, for the guest menu's Bestseller mark: plates of completed
 * bills over the last 30 days, worked out by {@link BestsellerCut}, kept for an hour per shop.
 *
 * <p>One aggregation on the {@code purchases {shopId, status, soldAt}} index: MongoDB adds the
 * plates up itself and sends one row per sellable ref, so a portion (@half) and its dish are
 * joined here, in Java. Lines sold from stock ({@code inventory:...}) are not dishes and are left
 * out.
 */
@Slf4j
@Component
public class CafeBestsellers {

  static final int WINDOW_DAYS = 30;
  static final long MAX_TIME_MS = 2_000;
  private static final String MENU_PREFIX = "menu:";

  private final MongoTemplate mongoTemplate;
  private final Cache<String, Set<String>> cache =
      Caffeine.newBuilder().expireAfterWrite(Duration.ofHours(1)).maximumSize(5000).build();

  public CafeBestsellers(MongoTemplate mongoTemplate) {
    this.mongoTemplate = mongoTemplate;
  }

  /** The menu item ids of the shop's bestsellers. */
  public Set<String> forShop(String shopId) {
    return cache.get(shopId, this::compute);
  }

  /** A failed or slow query must never break the guest menu: no marks, and no retry for a while. */
  private Set<String> compute(String shopId) {
    try {
      return BestsellerCut.pick(platesByMenuItem(shopId, Instant.now()));
    } catch (RuntimeException e) {
      log.warn("Could not work out bestsellers for shop {}: {}", shopId, e.getMessage());
      return Set.of();
    }
  }

  Map<String, Long> platesByMenuItem(String shopId, Instant now) {
    Instant from = now.minus(Duration.ofDays(WINDOW_DAYS));
    List<Document> pipeline =
        List.of(
            new Document(
                "$match",
                new Document("shopId", shopId)
                    .append("status", PurchaseStatus.COMPLETED.name())
                    .append("soldAt", new Document("$gte", Date.from(from)))),
            new Document("$project", new Document("_id", 0).append("items.sellableRef", 1).append("items.quantity", 1)),
            new Document("$unwind", "$items"),
            new Document("$match", new Document("items.sellableRef", new Document("$regex", "^menu:"))),
            new Document(
                "$group",
                new Document("_id", "$items.sellableRef")
                    .append(
                        "plates",
                        new Document(
                            "$sum",
                            new Document("$toDouble", new Document("$ifNull", List.of("$items.quantity", 0)))))));
    Map<String, Long> out = new HashMap<>();
    for (Document row :
        mongoTemplate
            .getCollection(mongoTemplate.getCollectionName(Purchase.class))
            .aggregate(pipeline)
            .maxTime(MAX_TIME_MS, TimeUnit.MILLISECONDS)) {
      String ref = row.getString("_id");
      Object plates = row.get("plates");
      if (ref == null || !(plates instanceof Number n)) {
        continue;
      }
      String rest = ref.substring(MENU_PREFIX.length());
      int at = rest.indexOf('@');
      String itemId = at < 0 ? rest : rest.substring(0, at);
      out.merge(itemId, Math.round(n.doubleValue()), Long::sum);
    }
    return out;
  }
}
