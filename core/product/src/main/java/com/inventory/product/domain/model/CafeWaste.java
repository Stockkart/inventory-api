package com.inventory.product.domain.model;

import java.time.Instant;
import java.util.List;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Ingredient thrown away (rotten potato, spilled milk), recorded by any staff member. The id is
 * {@code <shopId>|<requestId>}, so a repeated submit is stored once. Stock only: no money, no
 * journal. Quantities are whole base units.
 */
@Data
@Document(collection = "cafe_waste")
public class CafeWaste {

  public enum Reason { ROTTEN, SPILLED, EXPIRED, OTHER }

  @Id private String id;
  private String shopId;
  private String requestId;
  private String productId;
  private String productName;
  private String baseUnit;
  /** What was thrown away (the report's "thrown away"). */
  private int quantity;
  /** What left system stock: {@code quantity} unless stock was shorter. */
  private int deducted;
  /** Thrown away beyond system stock (the system had already lost track of it). */
  private int shortfall;
  private Reason reason;
  private String note;
  private String userId;
  private Instant createdAt;
  private List<IngredientLotChange> lots;
}
