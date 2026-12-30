package com.inventory.product.rest.dto.request;

import com.inventory.product.domain.model.enums.SchemeType;
import java.time.LocalDate;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

@Data
public class AddToCartRequest {

  private String businessType;
  /** Target an existing open quotation (CREATED). */
  private String purchaseId;
  /** When true, always start a new quotation instead of updating the latest open cart. */
  private Boolean createNewQuotation;
  private List<CartItem> items;
  // Customer info (optional)
  /** When set and linked to the shop, preferred over find-or-create. */
  private String customerId;
  private String customerName;
  private String customerAddress;
  private String customerPhone;
  private String customerEmail;
  private String customerGstin; // Optional: Customer GSTIN
  private String customerDlNo; // Optional: Customer D.L No.
  /** Last day the D.L. is valid; needed when this request gives the customer a new D.L. No. */
  private LocalDate customerDlExpiry;
  private String customerPan; // Optional: Customer PAN
  /** CONSUMER | RETAILER | DISTRIBUTOR | WHOLESALER */
  private String customerPartyType;
  /** Optional: links party to a registered StockKart user (same user id as UserAccount). */
  private String customerUserId;

  @Data
  public static class CartItem {
    /** Canonical line ref, e.g. {@code inventory:lotId} or {@code menu:itemId}. */
    private String sellableRef;
    /** @deprecated use {@code sellableRef} with {@code inventory:…} prefix */
    private String id;
    /** @deprecated use {@code sellableRef} with {@code menu:…} prefix */
    private String menuItemId;
    /** Optional: the line to change, when the bill holds one dish or lot on several lines. */
    private String lineRef;
    private Integer quantity;
    /** Optional base-unit quantity (e.g. tabs/ml) for loose sale. */
    private Integer baseQuantity;
    /** Optional sale/display unit (e.g. STRIP, PACK). Defaults to inventory baseUnit when omitted. */
    private String unit;
    /** Optional: preparation instruction for the kitchen, e.g. "no onion" (cafe only). */
    private String note;
    private BigDecimal priceToRetail;
    /** Optional: additional discount percentage for this item (0–100). Overrides inventory default when provided. */
    private BigDecimal saleAdditionalDiscount;
    /**
     * Optional: scheme type for selling.
     * - FIXED_UNITS: use schemePayFor / schemeFree (e.g. \"2 free on 10\").
     * - PERCENTAGE: use schemePercentage (e.g. 10 = 10% extra free).
     */
    private SchemeType schemeType;
    /** Optional when schemeType is FIXED_UNITS: pay for this many (e.g. 10). With schemeFree, \"schemeFree free on schemePayFor\". */
    private Integer schemePayFor;
    /** Optional when schemeType is FIXED_UNITS: free units per batch (e.g. 2). With schemePayFor=10 = \"2 free on 10\". */
    private Integer schemeFree;
    /** Optional when schemeType is PERCENTAGE: e.g. 10 = 10% extra free. */
    private BigDecimal schemePercentage;
    /**
     * Optional: name of a batch rate to bill this line at. A rule rate puts its base on the line
     * with its disc and scheme, which win over disc/scheme fields sent in the same item; a legacy
     * rate puts its price. Unknown names are rejected.
     */
    private String rateName;
  }
}

