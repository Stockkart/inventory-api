package com.inventory.product.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The four rows of the owner's "Get started" card on Overview (guided-tour R5.2). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GettingStartedResponse {
  /** The shop has at least one product. */
  private boolean hasProduct;
  /** The shop has at least one completed sale. */
  private boolean hasSale;
  /** Invoice layout settings were saved at least once, or a logo, signature or watermark was uploaded. */
  private boolean invoiceSetUp;
  /** Another active member works in the shop, or an invitation is waiting. */
  private boolean hasStaff;
}
