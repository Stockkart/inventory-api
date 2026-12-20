package com.inventory.product.domain.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The units of one stock lot that QR orders are holding, in one document per lot so a claim can be
 * one conditional write. An entry stops counting when its {@code expiresAt} passes; nothing sweeps
 * them, the next claim or read just ignores and drops them.
 */
@Data
@Document(collection = "cafe_stock_holds")
public class CafeStockHold {
  /** {@code shopId:lotId}. */
  @Id private String id;
  // Index {shopId} is created by hand (cafe-qr-indexes-*.py); a claim and a read go by _id.
  private String shopId;
  private String lotId;
  private List<Hold> holds = new ArrayList<>();

  @Data
  public static class Hold {
    private String orderId;
    private int baseQty;
    /** Null counts forever; the policy never writes null, it is read for safety. */
    private Instant expiresAt;
  }
}
