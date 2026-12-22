package com.inventory.product.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** How many UNUSED codes a delete request (or the owner's reject) changed. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BarcodeDeleteRequestResponse {
  private int requested;
}
