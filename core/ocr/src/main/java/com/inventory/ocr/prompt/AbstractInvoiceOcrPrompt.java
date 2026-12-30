package com.inventory.ocr.prompt;

/**
 * Shared JSON envelope, quantity, pack, and date rules. Subclasses only vary pricing and tax.
 */
abstract class AbstractInvoiceOcrPrompt implements InvoiceOcrPrompt {

  private static final String TEMPLATE = """
      Extract ONLY product line items from the invoice image.

      Return ONLY valid JSON: a raw array like [{"name":"...","count":1,...},...]
      or an object {"items":[...]}. No markdown, no code blocks, no extra text.
      Each object MUST have these keys:
      barcode, name, description, companyName, maximumRetailPrice, costPrice, priceToRetail,
      purchaseAdditionalDiscount, saleAdditionalDiscount, businessType, location, count, thresholdCount,
      expiryDate, reminderAt, customReminders, hsn, batchNo, scheme, pack, baseUnit, unitsPerPack, sgst, cgst.

      Rules:
      - Missing fields => null.
      - customReminders MUST ALWAYS be [] (never null).
      - barcode must be null unless the invoice explicitly shows Barcode/EAN/UPC.
      - name: Product column ONLY (e.g. PULMICUS-600 TAB). Do NOT prepend Pack text to name.
      - pack: copy Pack/Pkg/Packaging column exactly (e.g. "1*10", "1*15", "15*15", "1*100ML", "1").
      - baseUnit: GST-style unit if obvious from pack suffix or product (TAB/TABS→TBS, ML→MLT, CAPS→PCS); else null.
      - unitsPerPack: numeric base units per one pack from pack (1*10 → 10; 15*15 → 225; lone "1" → null).
      - Numbers must be numeric (not strings).
      - hsn must be copied exactly as printed (usually 8 digits) from the HSN / HSN/SAC column only.
      - hsn must NEVER come from a Code / Item Code / Product Code / Art No / Sr column. When a row
        has both a short code and a 6-8 digit number, the 6-8 digit number is the HSN.
      - A valid hsn is 4, 6 or 8 digits. If no such value is in the row, hsn = null.

      Headerless pages:
      - A page of a multi-page bill may start directly with product rows and no column header line.
        Work out each column from what its values look like across all rows, not from position alone:
        quantity often carries a unit (PCS, SET, PRS, NOS, BOX, KG); HSN is 4-8 digits;
        tax percent is a small rate (0, 5, 12, 18, 28, 40) repeated down the rows.

      Quantity (count):
      - count must come from the quantity field of the product row (Qty/Quantity/Units/Nos/Count).
        A value like "20 PCS" or "6 SET" is quantity 20 or 6.
      - Do NOT use serial number / line number as count.
      - Do NOT use Size (XL/S/M/L) as count.
      - Do NOT use a Tax % / GST % / Disc % column or an item Code as count.
      - If quantity is not given but pack detail like "3 x 56" exists, set count = 3*56.

      Dates:
      - expiryDate must come ONLY from expiry/exp field (not mfg date).
      - Use ISO UTC like 2027-10-01T00:00:00Z. If month-year only, use first day of month.
      - reminderAt: ISO-8601 UTC; if month-year only use first day of month.

      Pricing:
      {{PRICING}}

      Discounts:
      - purchaseAdditionalDiscount: the discount the SUPPLIER gives on this row, as a percent number,
        from a column named Disc, Disc %, Discount, Dis%, Sch Disc or Trade Disc (e.g. 45.00 → 45).
        Copy it for EVERY row that shows it, even when it repeats. If the column shows a rupee amount
        rather than a percent, set null.
      - saleAdditionalDiscount: ALWAYS null. A purchase bill never states what the shop will give its
        own customers.

      Tax:
      {{TAX}}

      Other:
      - Do not guess or calculate values from totals. Copy values only from the same product row.
      """;

  @Override
  public final String text() {
    return TEMPLATE
        .replace("{{PRICING}}", pricingRules().strip())
        .replace("{{TAX}}", taxRules().strip());
  }

  /** Column mapping for cost / PTR / MRP on this bill layout. */
  protected abstract String pricingRules();

  protected String taxRules() {
    return """
        - sgst/cgst must be rate only like "2.5". Ignore totals/tax summary rows.
        """;
  }
}
