package com.inventory.product.rest.dto.response;

import java.time.Instant;
import lombok.Data;

@Data
public class CafeTableResponse {
  private String id;
  private String name;
  private boolean active;
  private int sortOrder;
  /** Theme accent of the table's card; null means the app's own. */
  private String color;
  /** The shop's table-less QR (cafe Shop QR). */
  private boolean shopQr;
  private String qrToken;
  /** The full guest link the printed QR carries. */
  private String orderUrl;
  private Instant createdAt;
  private Instant updatedAt;
}
