package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.CafeWaste;
import com.inventory.product.domain.model.IngredientLotChange;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.RecordCafeWasteRequest;
import com.inventory.product.rest.dto.response.CafeWasteResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Throw away: any staff member takes ingredient stock off as waste, recorded with the user. Lots
 * are emptied in {@link IngredientLots} order (earliest expiry first); more than system stock
 * empties them and the rest is stored as {@code shortfall}, never refused. One {@link MongoTx}
 * flow per entry; the id {@code <shopId>|<requestId>} makes a repeat or a double tap write once.
 */
@Slf4j
@Service
public class CafeWasteService {

  private static final int MAX_NOTE = 200;

  private final MongoTemplate mongoTemplate;
  private final MongoTx mongoTx;
  private final ShopRepository shops;

  public CafeWasteService(MongoTemplate mongoTemplate, MongoTx mongoTx, ShopRepository shops) {
    this.mongoTemplate = mongoTemplate;
    this.mongoTx = mongoTx;
    this.shops = shops;
  }

  public CafeWasteResponse record(String shopId, String userId, RecordCafeWasteRequest request) {
    if (!StringUtils.hasText(shopId) || !StringUtils.hasText(userId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated or shop not found");
    }
    IngredientStock.requireCafe(shops, shopId);
    if (request == null) {
      throw new ValidationException("Choose the ingredient you threw away");
    }
    String requestId = IngredientStock.requestId(request.getRequestId());
    int quantity = IngredientStock.whole(request.getQuantity(), 1,
        "Enter how much was thrown away as a whole number above 0 (in the ingredient's unit)");
    CafeWaste.Reason reason = reason(request.getReason());
    String note = StringUtils.hasText(request.getNote()) ? request.getNote().trim() : null;
    if (note != null && note.length() > MAX_NOTE) {
      throw new ValidationException("Keep the note under " + MAX_NOTE + " characters");
    }
    Product product = StringUtils.hasText(request.getProductId())
        ? mongoTemplate.findOne(Query.query(Criteria.where("_id").is(request.getProductId().trim())
            .and("shopId").is(shopId)), Product.class)
        : null;
    if (product == null) {
      throw new ValidationException("This ingredient was not found in this shop. Reload and pick it again.");
    }
    String id = shopId + "|" + requestId;
    CafeWaste saved;
    try {
      saved = mongoTx.run(MongoTx.CAFE_WASTE, CafeRecipeDeduction.LOCK_PREFIX + shopId, () -> {
        CafeWaste existing = mongoTemplate.findById(id, CafeWaste.class);
        if (existing != null) {
          return existing; // a repeat of an entry already stored
        }
        List<Inventory> lots = mongoTemplate.find(Query.query(Criteria.where("shopId").is(shopId)
            .and("productId").is(product.getId()).and("currentBaseCount").gt(0)), Inventory.class);
        IngredientLots.Allocation taken = IngredientLots.allocate(lots, quantity);
        CafeWaste waste = new CafeWaste();
        waste.setId(id);
        waste.setShopId(shopId);
        waste.setRequestId(requestId);
        waste.setProductId(product.getId());
        waste.setProductName(product.getName());
        waste.setBaseUnit(product.getBaseUnit());
        waste.setQuantity(quantity);
        waste.setDeducted(taken.deducted());
        waste.setShortfall(taken.shortfall());
        waste.setReason(reason);
        waste.setNote(note);
        waste.setUserId(userId);
        waste.setCreatedAt(Instant.now());
        List<IngredientLotChange> changes = new ArrayList<>();
        taken.takes().forEach(t -> changes.add(new IngredientLotChange(t.lotId(), -t.quantity())));
        waste.setLots(changes);
        mongoTemplate.insert(waste); // first: with transactions off a failure under-takes, never twice
        for (IngredientLots.Take t : taken.takes()) {
          Inventory lot = lots.stream().filter(l -> l.getId().equals(t.lotId())).findFirst().orElseThrow();
          IngredientStock.change(mongoTemplate, shopId, lot, -t.quantity(), IngredientStock.factor(product),
              "throw-away " + id);
        }
        log.info("Thrown away {} {} of {} in shop {} by {} ({}), {} short", quantity, product.getBaseUnit(),
            product.getId(), shopId, userId, reason, taken.shortfall());
        return waste;
      });
    } catch (DuplicateKeyException e) {
      // the same request saved at the same moment by another call: that one counts
      saved = mongoTemplate.findById(id, CafeWaste.class);
      if (saved == null) {
        throw e;
      }
    }
    if (!product.getId().equals(saved.getProductId()) || saved.getQuantity() != quantity || saved.getReason() != reason) {
      throw new BaseException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
          "This entry was already saved with a different ingredient, amount or reason. Reload and enter it again.");
    }
    return toResponse(saved);
  }

  private static CafeWaste.Reason reason(String value) {
    if (StringUtils.hasText(value)) {
      try {
        return CafeWaste.Reason.valueOf(value.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException ignored) {
        // falls through to the message below
      }
    }
    throw new ValidationException("Choose why it was thrown away: Rotten, Spilled, Expired or Other");
  }

  static CafeWasteResponse toResponse(CafeWaste w) {
    CafeWasteResponse out = new CafeWasteResponse();
    out.setId(w.getId());
    out.setProductId(w.getProductId());
    out.setProductName(w.getProductName());
    out.setBaseUnit(w.getBaseUnit());
    out.setQuantity(w.getQuantity());
    out.setDeducted(w.getDeducted());
    out.setShortfall(w.getShortfall());
    out.setReason(w.getReason() == null ? null : w.getReason().name());
    out.setNote(w.getNote());
    out.setUserId(w.getUserId());
    out.setCreatedAt(w.getCreatedAt());
    return out;
  }
}
