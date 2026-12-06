package com.inventory.product.domain.model;

import com.inventory.common.constants.ChargeGst;
import com.inventory.product.domain.model.enums.ShopType;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.Instant;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "shops")
public class Shop {

  @Id
  private String shopId;
  private String name;
  private Location location;
  private String businessId;
  private String contactEmail;
  private String contactPhone;
  private String status;
  private boolean active;
  private Integer userLimit;
  private Integer userCount;
  private String initialAdminName;
  private String initialAdminEmail;
  private Instant createdAt;
  private Instant approvedAt;
  private String gstinNo; // Optional: GSTIN number
  private String fssai; // Optional: FSSAI license number
  private String dlNo; // Required for pharmacy/pharm business types
  private String panNo; // Optional: PAN number
  /**
   * @deprecated GST is set per product/lot, never per shop. Old shops still carry a value here; it
   * is no longer read anywhere and no longer accepted on registration. Kept only so stored
   * documents map without loss.
   */
  @Deprecated
  private String sgst;
  /** @deprecated see {@link #sgst}. */
  @Deprecated
  private String cgst;
  private String tagline; // Optional: Shop tagline, banner word, or highlight text
  private String planId; // Plan ID. null = trial.
  @Field("expiryDate")
  private Instant planExpiryDate;
  /** Shop type: RETAILER, DISTRIBUTOR, or WHOLESALER. Affects default price (MRP for retailer) and tax handling. */
  private ShopType shopType;
  /** Vertical plugin id (medical, apparel, cafe, …). Server source of truth — not sent by clients. */
  private String verticalId;
  /** Pinned vertical schema version (semver), e.g. 1.0.0. Selects row in vertical_schemas. */
  private String pluginVersion;
  /** Stable, unique, upper-case code other shops enter at registration, e.g. SK-AB2CD3. */
  private String referralCode;
  /**
   * How the shop last chose to charge GST on a sale's delivery charge / other charges, pre-filled
   * on the next bill. Null = never chosen: a shop with a GSTIN starts at the items' rates.
   */
  private ChargeGst defaultSaleDeliveryChargeGst;
  private ChargeGst defaultSaleOtherChargesGst;
}

