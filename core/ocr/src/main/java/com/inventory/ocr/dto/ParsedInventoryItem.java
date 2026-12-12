package com.inventory.ocr.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * DTO representing an inventory item parsed from an invoice image.
 * All date fields are ISO-8601 UTC strings (e.g. 2027-10-01T00:00:00Z) when present.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ParsedInventoryItem {
  private String barcode;
  private String name;
  private String description;
  private String companyName;
  private BigDecimal maximumRetailPrice;
  private BigDecimal costPrice;
  private BigDecimal priceToRetail;
  /** Discount the retailer gives customers; a purchase bill rarely says this, so usually null. */
  private BigDecimal saleAdditionalDiscount;
  /** Discount the vendor gave on this bill (the Disc % column), in percent. */
  private BigDecimal purchaseAdditionalDiscount;
  private String businessType;
  private String location;
  private Integer count;
  private Integer thresholdCount;
  private String expiryDate;       // ISO-8601 UTC, e.g. 2027-10-01T00:00:00Z
  private String reminderAt;       // ISO-8601 UTC
  private List<ParsedReminderDto> customReminders;
  private String hsn;
  private String batchNo;
  private Integer scheme;
  /** Deal column under Sales Scheme: pay-for units (e.g. 10). */
  private Integer schemePayFor;
  /** Free column under Sales Scheme: free units per batch (e.g. 1). */
  private Integer schemeFree;
  /** Vendor PO Sch. column: pay-for units (e.g. 10 in "10+1"). */
  private Integer purchaseSchemePayFor;
  /** Vendor PO Sch. column: free units (e.g. 1 in "10+1"). */
  private Integer purchaseSchemeFree;
  /** Rec.Date / purchase date in ISO-8601 UTC string. */
  private String purchaseDate;
  /** Raw Pack/Pkg column (e.g. 1*10, 1*100ML). */
  private String packDetail;
  /** GST UQC base unit inferred from pack or product name (e.g. TBS, MLT). */
  private String baseUnit;
  /** Base units per pack when pack shows e.g. 1*10 → 10. */
  private Integer unitsPerPack;
  private String sgst;
  private String cgst;

  /**
   * Ensure customReminders is never null.
   */
  public List<ParsedReminderDto> getCustomReminders() {
    return customReminders != null ? customReminders : new ArrayList<>();
  }

  public void setCustomReminders(List<ParsedReminderDto> customReminders) {
    this.customReminders = customReminders != null ? customReminders : new ArrayList<>();
  }
}
