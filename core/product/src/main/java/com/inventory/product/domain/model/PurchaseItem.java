package com.inventory.product.domain.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.SchemeType;
import com.inventory.product.util.PurchaseItemRefs;
import com.inventory.pluginengine.ref.SellableRef;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Transient;
import org.springframework.data.mongodb.core.mapping.Field;

import java.math.BigDecimal;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PurchaseItem {

  /** Canonical line identity: {@code inventory:lotId} or {@code menu:itemId}. */
  private String sellableRef;

  /**
   * Stable identity of <i>this</i> line, distinct from {@link #sellableRef}, which names only
   * what is being sold.
   *
   * <p>A table's QR order writes it: {@code CafeQrCashierService} gives each order's lines
   * {@code qr:<orderId>:<n>} when it puts them on the table's bill, and a merged bill keeps or
   * assigns one ({@code mv:<billId>:<n>}). Nothing else does: the Sell cart merges its own lines
   * by {@code sellableRef}, and the retired cafe tab/flush carried it from the tab line, so older
   * bills may carry one too. It matters because a bill can legitimately hold two lines with the
   * same {@code sellableRef} (2 naan from one order, 1 more from the next), which must stay
   * separately addressable: a targeted write aimed at one of them must not requantify the other,
   * whose {@code kotSentQuantity} is what the kitchen has, and a return counts and caps each by
   * its own ref. Null on a line the Sell screen added.
   */
  private String lineRef;

  /** Optional stock target when sale consumes inventory (e.g. cafe direct). */
  private String stockRef;

  /** {@code sku} | {@code menu} | {@code direct}. */
  private String sellMode;
  /**
   * Whether this line's price already contains its GST, frozen when the line was added. Null on
   * lines from before it existed, which are read by the MRP rule ({@link
   * com.inventory.product.utils.CheckoutUtils#isPriceGstInclusive}).
   */
  private Boolean priceIncludesGst;

  /** Legacy BSON field for reads before backfill. */
  @JsonIgnore
  @Field("inventoryId")
  private String mongoInventoryId;

  /** Legacy BSON field for reads before backfill. */
  @JsonIgnore
  @Field("menuItemId")
  private String mongoMenuItemId;

  private String name;
  /**
   * HSN recorded on the line at sale time.
   *
   * <p>Normally the lot answers this, but a line can outlive its lot -- stock is
   * consumed, and a migrated sale references a delivery that no longer exists.
   * Where the source states the HSN, keeping it on the line means the tax
   * summary does not depend on the lot still being there.
   */
  private String hsn;
  /**
   * Batch number, marketing company and expiry as printed on the sale.
   *
   * <p>The same reasoning as {@link #hsn}: the lot is normally the answer, but a
   * line outlives its lot and these three are what a pharmacy invoice is read
   * for -- a customer returning a strip is identified by its batch. Recording
   * them on the line keeps a reprint faithful to what was handed over.
   *
   * <p>Expiry is held as printed rather than as a date. It is stated to the
   * month, and parsing it into an instant would invent a day.
   */
  private String batchNo;

  private String companyName;

  private String expiryDate;

  private BillingMode billingMode;
  private BigDecimal quantity;
  private String saleUnit;
  private String baseUnit;
  private String packUnitUqc;
  private Integer baseQuantity;

  /**
   * Quantity the kitchen has been sent.
   *
   * <p>Null for every vertical except cafe, and for cafe lines that have never been sent. The
   * delta a punch sends is {@code baseQuantity - kotSentQuantity}: everything on a cart that has
   * never been punched, and only the newly added quantity on a later press. A reduction that
   * takes the line below this decrements it again, by exactly what was cancelled to the kitchen.
   */
  private Integer kotSentQuantity;

  /** Kitchen station, resolved and frozen when the line was added. */
  private String department;

  /** Order type of the guest order that added this line. Null on a line the Sell screen added. */
  private CafeOrderType orderType;

  /** Preparation instruction for the kitchen, e.g. "no onion". Never blank — blank means null. */
  private String note;

  /**
   * Extras chosen on this line (a crust, toppings), frozen at sale with their names and prices so
   * a bill and a credit note stay faithful if the menu changes. Their price is already inside
   * {@link #priceToRetail}; nothing adds it again. Null on a line with none.
   */
  private List<Extra> extras;

  /** Names of the chosen extras in order, for printing under the dish; null when there are none. */
  public List<String> extraNames() {
    if (extras == null || extras.isEmpty()) {
      return null;
    }
    return extras.stream().map(Extra::getName).toList();
  }

  /** One chosen extra as sold. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Extra {
    private String groupId;
    private String groupName;
    private String optionId;
    private String name;
    private BigDecimal price;
  }

  private Integer unitFactor;
  private List<AvailableUnit> availableUnits;
  private BigDecimal maximumRetailPrice;
  private BigDecimal priceToRetail;
  private BigDecimal discount;
  private BigDecimal saleAdditionalDiscount;
  /** The voucher this line's discount came from; null without one. */
  private String voucherCode;
  /** The base quantity {@code voucherOff} was given for: a smaller line keeps the same share. */
  private BigDecimal voucherQuantity;
  /** GST-inclusive rupees a customer's voucher takes off this line; stays fixed if the line changes. */
  private BigDecimal voucherOff;
  /** {@code totalAmount} as it would be without the voucher; null without one. */
  private BigDecimal totalBeforeVoucher;

  /** The line's amount as the order screens list it, with the voucher shown once below the lines. */
  public BigDecimal amountBeforeVoucher() {
    return totalBeforeVoucher != null ? totalBeforeVoucher : totalAmount;
  }

  /** {@code voucherOff} as a share of the line, 0 to 1, taken off after the line's own discount. */
  private BigDecimal voucherFraction;
  private BigDecimal totalAmount;
  private String sgst;
  private String cgst;
  private BigDecimal costPrice;
  private BigDecimal costTotal;
  private BigDecimal profit;
  private BigDecimal marginPercent;
  private SchemeType schemeType;
  private Integer schemePayFor;
  private Integer schemeFree;
  private BigDecimal schemePercentage;

  @Transient
  private BigDecimal purchaseAdditionalDiscount;
  @Transient
  private SchemeType purchaseSchemeType;
  @Transient
  private Integer purchaseSchemePayFor;
  @Transient
  private Integer purchaseSchemeFree;
  @Transient
  private BigDecimal purchaseSchemePercentage;

  /**
   * The rate this line is billed at: a picked batch rate's name, a system option picked as a rate
   * ({@code priceToRetail}, {@code maximumRetailPrice}, {@code costPrice}), or the batch's default
   * rule rate on a first add. Cleared (null) by a manual price, disc or scheme edit. Stored on
   * the cart line and returned on cart responses; null on lines saved before rate rules, and on
   * lines at the batch's own price.
   */
  private String appliedRateName;

  /**
   * Request-scoped: true when this incoming line carries a picked rule rate's terms
   * ({@code rateName}). The cart merge then takes its disc and scheme as they are, clearing a
   * scheme the rate does not have, instead of keeping the existing line's. Never stored.
   */
  @Transient
  @JsonIgnore
  private boolean rateTermsPicked;

  /**
   * Request-scoped: true when this incoming line is a system pick ({@code priceToRetail},
   * {@code maximumRetailPrice}, {@code costPrice}). The cart merge resets disc and scheme to the
   * batch's sale defaults only when the line in the cart is at a rule rate; otherwise it keeps
   * the line's own (a typed disc survives a PTR pick). Never stored.
   */
  @Transient
  @JsonIgnore
  private boolean systemRatePicked;

  /** Request-scoped: the {@code rateName} the incoming item carried, if any. Never stored. */
  @Transient
  @JsonIgnore
  private String requestedRateName;

  /**
   * Request-scoped: this incoming line's price was not sent by the request but filled in from
   * the batch (its selling price, or its default rule rate's base). When it merges into a line
   * already in the cart, the existing line keeps its own price. Never stored.
   */
  @Transient
  @JsonIgnore
  private boolean batchFilledPrice;

  /**
   * Request-scoped: the disc was not sent but filled in from the batch (its sale disc or its
   * default rule rate's). A line already in the cart keeps its own. Never stored.
   */
  @Transient
  @JsonIgnore
  private boolean batchFilledDisc;

  /**
   * Request-scoped: the scheme was not sent but filled in from the batch (its sale scheme or its
   * default rule rate's). A line already in the cart keeps its own. Never stored.
   */
  @Transient
  @JsonIgnore
  private boolean batchFilledScheme;

  /** Derived stock lot id for refunds/analytics and API backward compatibility. */
  @JsonProperty("inventoryId")
  public String getInventoryId() {
    return PurchaseItemRefs.stockLotId(this);
  }

  /** Derived menu item id for API backward compatibility. */
  @JsonProperty("menuItemId")
  public String getMenuItemId() {
    PurchaseItemRefs.normalize(this);
    SellableRef ref = SellableRef.parseLenient(sellableRef);
    return ref != null && ref.isMenu() ? ref.id() : null;
  }
}
