package com.inventory.product.domain.model;

import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One party at a table: the phone that scanned, its orders, and (from its first KOT) its bill.
 * Several groups can be open at one table at once. Only read here to refuse deleting a table that
 * still has an open group; the ordering flow (later PRs, also core/product) writes it.
 */
@Data
@Document(collection = "cafe_table_groups")
// Indexes are created by hand before deploy (cafe-qr-indexes-*.py): group_secret unique, the
// guest's only key; shop_table_status.
@CompoundIndexes({
  @CompoundIndex(name = "group_secret", def = "{'groupSecret': 1}", unique = true),
  @CompoundIndex(name = "shop_table_status", def = "{'shopId': 1, 'tableId': 1, 'status': 1}")
})
public class CafeTableGroup {
  @Id private String id;
  private String shopId;
  private String tableId;
  /** Random 128-bit secret handed to the guest's phone; never shown to staff. */
  private String groupSecret;
  /** Business date (IST) the group was opened on. */
  private String businessDate;
  private String customerName;
  private String customerPhone;
  /** Null until the group's first KOT creates its bill. */
  private String purchaseId;
  private CafeTableGroupStatus status = CafeTableGroupStatus.OPEN;
  private String closedReason;
  private Instant createdAt;
}
