package com.inventory.product.rest.dto.response;

import java.time.Instant;
import lombok.Data;

/** A stored throw-away entry. {@code shortfall} > 0: more was thrown than system stock held. */
@Data
public class CafeWasteResponse {
  private String id;
  private String productId;
  private String productName;
  private String baseUnit;
  private int quantity;
  private int deducted;
  private int shortfall;
  private String reason;
  private String note;
  private String userId;
  private Instant createdAt;
}
