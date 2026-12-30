package com.inventory.product.rest.dto.request;

import lombok.Data;

/** Create or update a table. On update a field left out stays as it is. */
@Data
public class CafeTableRequest {
  private String name;
  private Boolean active;
  private Integer sortOrder;
  /** Theme accent for the table's card; empty goes back to the app's own. */
  private String color;
}
