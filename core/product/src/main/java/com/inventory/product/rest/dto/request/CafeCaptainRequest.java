package com.inventory.product.rest.dto.request;

import lombok.Data;

/** Who serves a table's session. */
@Data
public class CafeCaptainRequest {
  /** Blank takes the name off. */
  private String name;
}
