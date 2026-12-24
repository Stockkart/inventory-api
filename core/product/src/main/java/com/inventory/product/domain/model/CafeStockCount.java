package com.inventory.product.domain.model;

import java.time.Instant;
import java.util.List;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One stock count by the owner or a manager: counted lines only. Each line keeps the system stock
 * read when the count was entered and what was counted; the difference was applied to current
 * stock on save (not an overwrite, so sales in between are kept). The id is {@code
 * <shopId>|<requestId>}, so a repeated submit is applied once. Stock only: no money, no journal.
 */
@Data
@Document(collection = "cafe_stock_counts")
public class CafeStockCount {

  @Id private String id;
  private String shopId;
  private String requestId;
  private String userId;
  private Instant countedAt;
  private List<Line> lines;

  /** One counted ingredient, whole base units. */
  @Data
  public static class Line {
    private String productId;
    private String productName;
    private String baseUnit;
    /** System stock the counter saw when entering the count. */
    private int systemAtEntry;
    /** System stock when the count was saved (sales in between make it lower). */
    private long systemAtSave;
    private int counted;
    /** {@code systemAtEntry - counted}; negative = found extra. */
    private int loss;
    /** What stock actually moved: {@code -loss}, unless a loss was larger than the stock left. */
    private int applied;
    private List<IngredientLotChange> lots;
  }
}
