package com.inventory.taxation.domain.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A line the GSTR-1 reports under an HSN the portal will reject (blank, or not 4, 6 or 8 digits).
 * Listed so the shop can fix the product before filing instead of finding out on the portal.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GstHsnIssue {

  /** Invoice or credit note number the line is on. */
  private String documentNo;
  private String itemName;
  /** The code as stored; null when there is none. */
  private String hsn;
}
