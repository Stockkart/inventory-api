package com.inventory.product.domain.model;

import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One party at a table: its orders and its bill. A guest's phone opens it with a first order, or a
 * cashier opens it with a bill; then the name and phone may be null.
 * Several groups can be open at one table at once. {@code CafeTableOccupancy} says which of them
 * hold the table.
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
  /** The shared bill. Null in a guest's session until its first KOT makes one. */
  private String purchaseId;
  private CafeTableGroupStatus status = CafeTableGroupStatus.OPEN;
  private String closedReason;
  /**
   * Read only: set by an earlier version (#454) on a session it kept open after paying, with
   * {@code purchaseId} let go. Such a session is over for ordering ({@code CafeTableOccupancy#hasEnded},
   * cafe-dine-in-ux I3); nothing writes it now.
   */
  private Instant settledAt;
  /**
   * A Shop QR guest's token, from the cafe bill token sequence (cafe Shop QR): set on the first
   * order, kept when a table is assigned, and put on the bill made for this session.
   */
  private String tokenNo;
  /** Who serves the table. Free text: an employee's name, or one typed in. */
  private String captainName;
  private Instant createdAt;

  /**
   * The last Served press for this party (cafe-dine-in-ux F3, F4): the instant it stamped on the
   * bill's rounds and on the phone orders it delivered. Null when there is nothing to undo.
   */
  private Instant servedAt;

  /** The {@code Idempotency-Key} of that press; a retry of it marks nothing again. */
  private String servedKey;

  /** The {@code Idempotency-Key} of the last undo ("Not served yet"); a retry of it undoes nothing more. */
  private String unservedKey;
}
