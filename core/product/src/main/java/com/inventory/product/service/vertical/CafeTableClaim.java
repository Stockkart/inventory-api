package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeTable;
import java.time.Duration;
import java.time.Instant;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/**
 * Takes a table for one session, for shops that allow one customer per table.
 *
 * <p>Sessions opened while the shop allowed several have no claim, so callers also check {@link
 * CafeTableOccupancy#holding}.
 */
@Component
public class CafeTableClaim {

  /** How long a claim counts by itself, before its session's first order or item is saved. */
  static final Duration CLAIM_GRACE = Duration.ofSeconds(30);

  private final CafeTableOccupancy occupancy;
  private final MongoTemplate mongoTemplate;

  public CafeTableClaim(CafeTableOccupancy occupancy, MongoTemplate mongoTemplate) {
    this.occupancy = occupancy;
    this.mongoTemplate = mongoTemplate;
  }

  /** {@code table} as just read; false when another session has it or took it since that read. */
  public boolean tryClaim(CafeTable table, String groupId, Instant now) {
    if (!groupId.equals(table.getClaimGroupId()) && isLive(table, now)) {
      return false;
    }
    // claimedAt too: a stale claim renewed by its own session since the read must not be replaced.
    Criteria stillClaimable =
        Criteria.where("_id")
            .is(table.getId())
            .orOperator(
                Criteria.where("claimGroupId").is(groupId),
                Criteria.where("claimGroupId")
                    .is(table.getClaimGroupId())
                    .and("claimedAt")
                    .is(table.getClaimedAt()));
    return mongoTemplate.findAndModify(
            Query.query(stillClaimable),
            new Update().set("claimGroupId", groupId).set("claimedAt", now),
            CafeTable.class)
        != null;
  }

  /** Does nothing when the table is now another session's. */
  public void release(String tableId, String groupId) {
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(tableId).and("claimGroupId").is(groupId)),
        new Update().unset("claimGroupId").unset("claimedAt"),
        CafeTable.class);
  }

  private boolean isLive(CafeTable table, Instant now) {
    String holder = table.getClaimGroupId();
    if (holder == null) {
      return false;
    }
    Instant claimedAt = table.getClaimedAt();
    return (claimedAt != null && claimedAt.isAfter(now.minus(CLAIM_GRACE)))
        || occupancy.holding(table.getShopId(), table.getId()).stream()
            .anyMatch(s -> holder.equals(s.group().getId()));
  }
}
