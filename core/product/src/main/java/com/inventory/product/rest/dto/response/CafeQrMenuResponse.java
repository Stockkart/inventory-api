package com.inventory.product.rest.dto.response;

import com.inventory.product.domain.model.CafePaymentTiming;
import java.math.BigDecimal;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

/** What the guest's phone needs to show the menu. Prices are as the shop set them. */
@Data
public class CafeQrMenuResponse {
  private String shopName;
  /** The shop's logo, relative to the API origin like a dish photo; null when none (cafe menu logo). */
  private String logoUrl;
  private String tableName;
  private boolean pricesIncludeGst;
  private CafePaymentTiming paymentTiming;
  /** The shop allows one customer per table and someone has this one. */
  private boolean tableTaken;
  /** Opened from the shop's table-less QR (cafe Shop QR): the guest gets a token, not a table. */
  private boolean shopQr;
  /** Present only when the shop chose to show its UPI details. */
  private String upiId;
  private String upiQrImageUrl;
  private List<Section> sections;
  /** Shop vouchers running now that the owner shows to customers. */
  private List<Offer> offers;
  /** The extra groups the listed dishes use, each once; dishes name them by id. */
  private List<ExtraGroup> extraGroups;

  @Data
  @AllArgsConstructor
  public static class Offer {
    private String code;
    private String text;
  }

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
    /** {@code VEG}, {@code EGG} or {@code NON_VEG}; null when the owner has not marked the dish. */
    private String foodType;
    private boolean spicy;
    private String description;
    /** Relative to the API base, e.g. {@code /api/public/cafe/t/{token}/photos/dish-x.jpg}; null when none. */
    private String photoUrl;
    /** Among the shop's top sellers of the last 30 days. */
    private boolean bestseller;
    /** Ids into {@link CafeQrMenuResponse#getExtraGroups()}; null when the dish has none. */
    private List<String> extraGroupIds;
  }

  @Data
  public static class ExtraGroup {
    private String id;
    private String name;
    private boolean required;
    private int min;
    private int max;
    private List<ExtraOption> options;
  }

  @Data
  public static class ExtraOption {
    private String id;
    private String name;
    /** Added to the dish's price; the quote endpoint gives the total. */
    private BigDecimal price;
    private String foodType;
    /** False when switched off: shown greyed, and an order naming it is refused. */
    private boolean available;
  }

  @Data
  public static class Portion {
    /** Send {@code sellableRef + "@" + id}. */
    private String id;
    private String name;
    private BigDecimal price;
  }
}
