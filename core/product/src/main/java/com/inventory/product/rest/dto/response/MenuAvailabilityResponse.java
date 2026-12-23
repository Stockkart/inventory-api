package com.inventory.product.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The menu's revision after the change, so an open editor knows its copy is out of date. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MenuAvailabilityResponse {
  private int revision;
}
