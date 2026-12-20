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
// public lookup; shop_name_key unique, so a shop cannot have two tables called "T1".
@CompoundIndexes({
  @CompoundIndex(name = "shop_name_key", def = "{'shopId': 1, 'nameKey': 1}", unique = true)
})
public class CafeTable {
  @Id private String id;
  private String shopId;
  private String name;
  /** The name lower-cased, for the uniqueness check; never shown. */
  private String nameKey;
  private boolean active = true;
  private int sortOrder;
  /** 128-bit random, URL-safe. Unique across all shops. */
  private String qrToken;
  private Instant createdAt;
  private Instant updatedAt;
}
