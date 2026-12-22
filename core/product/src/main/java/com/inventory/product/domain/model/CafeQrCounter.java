package com.inventory.product.domain.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Daily QR order number per shop; id is {@code shopId:yyyy-MM-dd} (IST), bumped with $inc. */
@Data
@Document(collection = "cafe_qr_counters")
public class CafeQrCounter {
  @Id private String id;
  private int next;
}
