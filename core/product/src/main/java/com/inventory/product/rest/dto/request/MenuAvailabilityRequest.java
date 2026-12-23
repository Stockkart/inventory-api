package com.inventory.product.rest.dto.request;

import java.util.List;
import lombok.Data;

/** Dishes to mark available or sold out: the only menu change a cashier may make. */
@Data
public class MenuAvailabilityRequest {

  private List<Change> items;

  @Data
  public static class Change {
    private String id;
    private Boolean available;
  }
}
