package com.inventory.user.rest.dto.response;

import com.inventory.common.gst.PostalAddress;
import com.inventory.user.domain.model.enums.CustomerPartyType;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class CustomerDto {
  private String customerId;
  private String name;
  private String phone;
  private String address;
  private PostalAddress postalAddress;
  private String email;
  private String gstin;
  private Instant gstinVerifiedAt;
  private String gstinStatus;
  private String dlNo;
  private String pan;
  /** PAN derived from GSTIN: 10 chars from 3rd character (1-based). */
  private String panNo;
  /** Optional. Set when customer is linked to a registered user. */
  private String userId;
  private CustomerPartyType partyType;
  /** True for the shop walk-in / name-address-only placeholder. */
  private Boolean isGeneral;
  private Instant createdAt;
  private Instant updatedAt;
  /** Create only: true when the typed email was not saved because of the saved one; else null. */
  private Boolean emailNotSaved;
  /** Create only: true when the typed phone was not saved because of the saved one; else null. */
  private Boolean phoneNotSaved;
}
