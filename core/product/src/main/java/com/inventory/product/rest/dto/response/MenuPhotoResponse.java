package com.inventory.product.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The key of a dish photo just stored; the next menu save puts it on a dish. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MenuPhotoResponse {
  private String photoKey;
}
