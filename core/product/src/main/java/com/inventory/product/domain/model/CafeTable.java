package com.inventory.product.domain.model;

import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A dine-in table of a cafe, with the random token its QR code carries.
 *
 * <p>The token, never the id, is what appears on the printed QR and in the public URL, so a guest
 * who scans one table cannot walk to another by counting. Regenerating it retires the old printed
 * code.
 */
@Data
@Document(collection = "cafe_tables")
// Indexes are created by hand before deploy (cafe-qr-indexes-*.py): qr_token unique, which is the
// public lookup; shop_name_key unique, so a shop cannot have two tables called "T1"; shop_sort,
// the list.
@CompoundIndexes({
  @CompoundIndex(name = "qr_token", def = "{'qrToken': 1}", unique = true),
  @CompoundIndex(name = "shop_name_key", def = "{'shopId': 1, 'nameKey': 1}", unique = true),
  @CompoundIndex(name = "shop_sort", def = "{'shopId': 1, 'sortOrder': 1}")
})
public class CafeTable {
  @Id private String id;
  private String shopId;
  private String name;
  /** The name lower-cased, for the uniqueness check; never shown. */
  private String nameKey;
  private boolean active = true;
  private int sortOrder;
  /** Theme accent of the table's card on Dine In; null means the app's own. */
  private String color;
  /** 128-bit random, URL-safe. Unique across all shops. */
  private String qrToken;
  /**
   * The shop's one table-less QR (cafe Shop QR): guests order without a table, staff may assign one
   * later. Hidden from the tables list; always takes several customers; cannot be renamed or deleted.
   */
  private boolean shopQr;
  /** The session that took the table while one customer per table is on; null means unclaimed. */
  private String claimGroupId;
  private Instant claimedAt;
  private Instant createdAt;
  private Instant updatedAt;
}
