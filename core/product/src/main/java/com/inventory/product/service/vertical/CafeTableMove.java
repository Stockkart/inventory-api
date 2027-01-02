package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import java.time.Instant;
import java.util.List;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Moves a guest (a table session) to another table of the shop: the session, its phone orders and
 * its open shared bill take the new table (cafe-dine-in-ux H3). Kitchen tickets already printed keep
 * the old table's name.
 *
 * <p>A shop with one customer per table moves a guest only to a table nobody holds, and the guest
 * takes that table's claim; with several customers per table the guest may join a taken table. A
 * session that has ended (paid, cancelled, freed) does not move. Running it again after it went
 * through changes nothing.
 */
@Service
public class CafeTableMove {

  private final CafeTableGroupRepository groups;
  private final CafeTableRepository tables;
  private final CafeQrSettingsRepository settings;
  private final PurchaseRepository purchases;
  private final CafeTableOccupancy occupancy;
  private final CafeTableClaim claim;
  private final MongoTemplate mongoTemplate;

  public CafeTableMove(
      CafeTableGroupRepository groups,
      CafeTableRepository tables,
      CafeQrSettingsRepository settings,
      PurchaseRepository purchases,
      CafeTableOccupancy occupancy,
      CafeTableClaim claim,
      MongoTemplate mongoTemplate) {
    this.groups = groups;
    this.tables = tables;
    this.settings = settings;
    this.purchases = purchases;
    this.occupancy = occupancy;
    this.claim = claim;
    this.mongoTemplate = mongoTemplate;
  }

  public void move(String shopId, String groupId, String tableId) {
    if (!StringUtils.hasText(shopId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Shop not selected or user not authenticated");
    }
    if (!StringUtils.hasText(tableId)) {
      throw new ValidationException("Pick the table to move the guest to");
    }
    String to = tableId.trim();
    CafeTableGroup group =
        groups.findByIdAndShopId(groupId, shopId)
            .orElseThrow(() -> new ResourceNotFoundException("Session", "id", groupId));
    String from = group.getTableId();
    // A retry of a move that went through.
    if (to.equals(from)) {
      return;
    }
    Purchase bill = group.getPurchaseId() == null ? null : purchases.findById(group.getPurchaseId()).orElse(null);
    if (group.getStatus() != CafeTableGroupStatus.OPEN || CafeTableOccupancy.hasEnded(group, bill)) {
      throw new ValidationException("This guest's session has ended, so it cannot move");
    }
    CafeTable target =
        tables.findByIdAndShopId(to, shopId).orElseThrow(() -> new ResourceNotFoundException("Table", "id", to));
    if (!target.isActive()) {
      throw new ValidationException("Table " + target.getName() + " is disabled. Enable it first.");
    }
    if (target.isShopQr()) {
      throw new ValidationException("Pick a table to move the guest to");
    }
    boolean oneCustomer = !settings.findById(shopId).map(CafeQrSettings::allowsMultipleCustomers).orElse(true);
    if (oneCustomer
        && (!occupancy.holding(shopId, to).isEmpty() || !claim.tryClaim(target, group.getId(), Instant.now()))) {
      throw new BaseException(ErrorCode.CAFE_TABLE_TAKEN, "Table " + target.getName() + " is taken. Pick a free table.");
    }
    long moved =
        mongoTemplate
            .updateFirst(
                Query.query(
                    Criteria.where("_id").is(group.getId())
                        .and("shopId").is(shopId)
                        .and("tableId").is(from)
                        .and("status").is(CafeTableGroupStatus.OPEN)),
                new Update().set("tableId", to),
                CafeTableGroup.class)
            .getModifiedCount();
    if (moved == 0) {
      if (oneCustomer) {
        claim.release(to, group.getId());
      }
      throw new ValidationException("This guest changed a moment ago. Open the table again.");
    }
    mongoTemplate.updateMulti(
        Query.query(Criteria.where("groupId").is(group.getId()).and("shopId").is(shopId)),
        new Update().set("tableId", to).set("tableName", target.getName()),
        CafeTableOrder.class);
    if (bill != null) {
      mongoTemplate.updateFirst(
          Query.query(
              Criteria.where("_id").is(bill.getId())
                  .and("status").in(List.of(PurchaseStatus.CREATED, PurchaseStatus.PENDING))),
          new Update().set("tableLabel", target.getName()),
          Purchase.class);
    }
    claim.release(from, group.getId());
  }
}
