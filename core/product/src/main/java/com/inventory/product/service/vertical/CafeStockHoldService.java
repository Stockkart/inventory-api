package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeStockHold;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.UpdateOptions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * Holds stock for QR orders so two phones cannot both take the last unit.
 *
 * <p>There is no cron and no transaction. A claim is one {@code findOneAndUpdate} whose filter
 * checks the room and whose pipeline update drops dead entries and appends this one, so the check
 * and the write cannot be separated by another claim. Expiry is read, never swept: an entry whose
 * {@code expiresAt} has passed is ignored by every read and dropped by the next claim.
 *
 * <p>Two steps, on purpose. A single upsert would skip the room check on the first claim of a lot
 * (nothing to match) and, once the document exists but the check fails, try to insert a second
 * document with the same id and fail with a duplicate key instead of saying "sold out".
 */
@Service
public class CafeStockHoldService {

  static final String COLLECTION = "cafe_stock_holds";
  /** Stands in for "no expiry" inside the pipeline, where a missing date must still compare. */
  private static final Date FAR_FUTURE = Date.from(Instant.parse("9999-01-01T00:00:00Z"));

  private final MongoTemplate mongoTemplate;

  public CafeStockHoldService(MongoTemplate mongoTemplate) {
    this.mongoTemplate = mongoTemplate;
  }

  /**
   * Takes {@code baseQty} of the lot for {@code orderId} until {@code expiresAt}, if the other live
   * holds plus this one stay within {@code limit} (the lot's physical count minus what open Sell
   * bills already reserve). False means sold out; nothing is held. A repeat claim by the same order
   * replaces its earlier entry rather than adding to it.
   */
  public boolean claim(
      String shopId, String lotId, String orderId, int baseQty, int limit, Instant expiresAt) {
    if (baseQty <= 0) {
      return true;
    }
    String id = idOf(shopId, lotId);
    ensureDocument(id, shopId, lotId);
    Document filter =
        new Document("_id", id)
            .append(
                "$expr",
                new Document(
                    "$lte",
                    List.of(
                        new Document(
                            "$add", List.of(liveHeldByOthers(orderId), baseQty)),
                        Math.max(limit, 0))));
    Document entry =
        new Document("orderId", orderId)
            .append("baseQty", baseQty)
            .append("expiresAt", Date.from(expiresAt));
    List<Bson> pipeline =
        List.of(
            new Document(
                "$set",
                new Document(
                    "holds",
                    new Document(
                        "$concatArrays",
                        List.of(liveEntriesOfOthers(orderId), List.of(entry))))));
    Document claimed =
        mongoTemplate
            .getCollection(COLLECTION)
            .findOneAndUpdate(
                filter,
                pipeline,
                new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
    return claimed != null;
  }

  /** Gives the order's units back. A no-op when it holds none. */
  public void release(String shopId, String lotId, String orderId) {
    mongoTemplate
        .getCollection(COLLECTION)
        .updateOne(
            new Document("_id", idOf(shopId, lotId)),
            new Document("$pull", new Document("holds", new Document("orderId", orderId))));
  }

  /** Moves the order's expiry, e.g. to keep it until the end of the business day. */
  public void extend(String shopId, String lotId, String orderId, Instant expiresAt) {
    Document retimed =
        new Document(
            "$map",
            new Document("input", "$holds")
                .append("as", "h")
                .append(
                    "in",
                    new Document(
                        "$cond",
                        List.of(
                            new Document("$eq", List.of("$$h.orderId", orderId)),
                            new Document(
                                "$mergeObjects",
                                List.of("$$h", new Document("expiresAt", Date.from(expiresAt)))),
                            "$$h"))));
    mongoTemplate
        .getCollection(COLLECTION)
        .updateOne(
            new Document("_id", idOf(shopId, lotId)),
            List.of(new Document("$set", new Document("holds", retimed))),
            new UpdateOptions());
  }

  /**
   * Live held units per lot, for availability. Read only: it never writes, so polling the queue or
   * a search cannot make a hold last longer.
   */
  public Map<String, Integer> liveHeldByLot(String shopId, Collection<String> lotIds) {
    if (lotIds == null || lotIds.isEmpty()) {
      return Map.of();
    }
    List<String> ids = new ArrayList<>();
    for (String lotId : lotIds) {
      ids.add(idOf(shopId, lotId));
    }
    List<CafeStockHold> docs =
        mongoTemplate.find(Query.query(Criteria.where("_id").in(ids)), CafeStockHold.class);
    Instant now = Instant.now();
    Map<String, Integer> held = new HashMap<>();
    for (CafeStockHold doc : docs) {
      int sum = 0;
      for (CafeStockHold.Hold hold : doc.getHolds()) {
        if (hold.getExpiresAt() == null || hold.getExpiresAt().isAfter(now)) {
          sum += hold.getBaseQty();
        }
      }
      if (sum > 0) {
        held.put(doc.getLotId(), sum);
      }
    }
    return held;
  }

  /**
   * Which orders hold each lot right now (live entries only), for the cashier's "hold live /
   * expired" badge. Read only, like {@link #liveHeldByLot}.
   */
  public Map<String, java.util.Set<String>> liveOrderIdsByLot(String shopId, Collection<String> lotIds) {
    if (lotIds == null || lotIds.isEmpty()) {
      return Map.of();
    }
    List<String> ids = new ArrayList<>();
    for (String lotId : lotIds) {
      ids.add(idOf(shopId, lotId));
    }
    Instant now = Instant.now();
    Map<String, java.util.Set<String>> out = new HashMap<>();
    for (CafeStockHold doc : mongoTemplate.find(Query.query(Criteria.where("_id").in(ids)), CafeStockHold.class)) {
      java.util.Set<String> live = new java.util.HashSet<>();
      for (CafeStockHold.Hold hold : doc.getHolds()) {
        if (hold.getExpiresAt() == null || hold.getExpiresAt().isAfter(now)) {
          live.add(hold.getOrderId());
        }
      }
      out.put(doc.getLotId(), live);
    }
    return out;
  }

  private void ensureDocument(String id, String shopId, String lotId) {
    try {
      mongoTemplate
          .getCollection(COLLECTION)
          .updateOne(
              new Document("_id", id),
              new Document(
                  "$setOnInsert",
                  new Document("shopId", shopId).append("lotId", lotId).append("holds", List.of())),
              new UpdateOptions().upsert(true));
    } catch (DuplicateKeyException | com.mongodb.MongoWriteException e) {
      // Another claim created it between our look and our insert; it exists, which is the goal.
    }
  }

  /** Entries still counting and not this order's own (a re-claim replaces it). */
  private static Document liveEntriesOfOthers(String orderId) {
    return new Document(
        "$filter",
        new Document("input", "$holds")
            .append("as", "h")
            .append(
                "cond",
                new Document(
                    "$and",
                    List.of(
                        new Document("$ne", List.of("$$h.orderId", orderId)),
                        new Document(
                            "$gt",
                            List.of(
                                new Document("$ifNull", List.of("$$h.expiresAt", FAR_FUTURE)),
                                "$$NOW"))))));
  }

  private static Document liveHeldByOthers(String orderId) {
    return new Document(
        "$sum",
        new Document(
            "$map",
            new Document("input", liveEntriesOfOthers(orderId))
                .append("as", "h")
                .append("in", "$$h.baseQty")));
  }

  static String idOf(String shopId, String lotId) {
    return shopId + ":" + lotId;
  }
}
