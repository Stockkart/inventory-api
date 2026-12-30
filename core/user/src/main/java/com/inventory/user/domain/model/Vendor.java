package com.inventory.user.domain.model;

import com.inventory.common.gst.PostalAddress;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.PurchaseTaxTreatment;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import com.inventory.user.utils.DrugLicence;
import java.time.LocalDate;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "vendors")
public class Vendor {

  @Id
  private String id;
  private String name;
  private String contactEmail;
  private String contactPhone;
  /** Free-text address as typed on older records and bills. Kept for display and search. */
  private String address;
  /** The address as fields; {@code stateCode} is what the tax code reads. */
  private PostalAddress postalAddress;
  private String companyName;
  private String businessType;
  private String gstinUin; // GSTIN or UIN (Unique Identification Number)
  /** When the GST network last confirmed this GSTIN; null when it has not been verified. */
  private Instant gstinVerifiedAt;
  /** The network's status at that time: Active, Cancelled, Suspended, … */
  private String gstinStatus;
  private String dlNo; // Drug licence number, as printed on a pharmacy bill
  /** Last day the D.L. is valid. Required when {@code dlNo} is set; null on rows saved before it was asked for. */
  private LocalDate dlExpiry;
  /** Optional link to UserAccount when vendor is a registered user. */
  private String userId;
  /**
   * How this supplier's bills state their line amounts: INCLUSIVE of GST or EXCLUSIVE of it.
   *
   * <p>A property of the supplier because it is a property of their billing software, not of any
   * one bill. It prefills the entry form so an operator is not asked the same question on every
   * invoice from the same vendor, and any individual bill can still say otherwise.
   *
   * <p>Null until someone says, and read as EXCLUSIVE -- the convention every path assumed before
   * the distinction was recorded.
   */
  private PurchaseTaxTreatment defaultTaxTreatment;
  /**
   * Whether this supplier charges GST on shipping, and on other charges, as its last bill that
   * said so did. Prefills the next bill; null means no GST.
   */
  private ChargeGst defaultShippingGst;
  private ChargeGst defaultOtherChargesGst;
  private Instant createdAt;
  private Instant updatedAt;

  /** True once the D.L. expiry date has passed (India date); null when there is no expiry date. */
  public Boolean dlExpiredToday() {
    return DrugLicence.isExpired(dlExpiry, DrugLicence.today());
  }
}
