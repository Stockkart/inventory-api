package com.inventory.product.rest.dto.response;

import com.inventory.product.domain.model.CafePaymentTiming;
import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/** What the guest's phone needs to show the menu. Prices are as the shop set them. */
@Data
public class CafeQrMenuResponse {
  private String shopName;
  private String tableName;
  private boolean pricesIncludeGst;
  private CafePaymentTiming paymentTiming;
  /** Present only when the shop chose to show its UPI details. */
  private String upiId;
  private String upiQrImageUrl;
  private List<Section> sections;

  @Data
  public static class Section {
    private String title;
    private List<Item> items;
  }

  @Data
  public static class Item {
    /** What to send back as {@code sellableRef} (without a portion). */
    private String sellableRef;
    private String name;
    /** Single price; null when the item has portions. */
    private BigDecimal price;
    private List<Portion> portions;
    private boolean soldOut;
  }

  @Data
  public static class Portion {
    /** Send {@code sellableRef + "@" + id}. */
    private String id;
    private String name;
    private BigDecimal price;
  }
}
