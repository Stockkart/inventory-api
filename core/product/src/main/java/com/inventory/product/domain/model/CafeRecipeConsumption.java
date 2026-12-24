package com.inventory.product.domain.model;

import java.time.Instant;
import java.util.List;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The ingredients one completed cafe bill took off stock by its recipes. The id is the bill's id,
 * so a bill can be deducted at most once. Written in the same transaction as the lot changes and
 * the bill's {@code stockDeducted} mark. Stock only: no money, no journal.
 */
@Data
@Document(collection = "cafe_recipe_consumptions")
public class CafeRecipeConsumption {

  /** The purchase (bill) id. */
  @Id private String id;
  private String shopId;
  private String purchaseId;
  /** The bill's sale time (Restock and suggestions read by it). */
  private Instant soldAt;
  private List<Line> lines;
  private List<LotTake> lots;
  /** Portions and extras sold on this bill with no recipe: nothing was taken for them. */
  private List<String> missingTargets;
  private Instant createdAt;

  /** Per ingredient, in base units. {@code expected = deducted + shortfall}. */
  @Data
  public static class Line {
    private String productId;
    private int expected;
    /** What actually left the shelf (Restock usage reads only this). */
    private int deducted;
    /** What the recipes asked for beyond the stock there was (recipe ratio only). */
    private int shortfall;
  }

  /** Base units taken from one lot. */
  @Data
  public static class LotTake {
    private String lotId;
    private String productId;
    private int quantity;
  }
}
