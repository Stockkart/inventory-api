package com.inventory.product.domain.model;

import com.inventory.common.constants.ChargeGst;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.EstimateState;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "purchases")
@CompoundIndexes({
    @CompoundIndex(
        name = "shop_customer_status_soldAt",
        def = "{'shopId': 1, 'customerId': 1, 'status': 1, 'soldAt': -1}")
})
public class Purchase {

  @Id
  private String id;
  /** System-wide unique money transaction id (UUID); set when sale is COMPLETED. */
  @Indexed(unique = true, sparse = true)
  private String txnId;
  private String invoiceNo;
  private String businessType;
  private BillingMode billingMode;
  /**
   * SALE (default / legacy null) vs ESTIMATE. Orthogonal to {@link #billingMode} and {@link
   * #status}.
   */
  private DocumentType documentType;
  /** Only set when {@link #documentType} is ESTIMATE. */
  private EstimateState estimateState;
  /** Assigned estimate series number (e.g. EST-00012); independent of invoiceNo. */
  private String estimateNo;
  /** Set when this estimate was converted into a sale cart/invoice. */
  private String convertedToPurchaseId;
  /** On a SALE cart created from an estimate — points back to the source estimate. */
  private String sourceEstimateId;
  /** When the estimate was locked for print (estimate documents only). */
  private Instant lockedAt;
  /** User who locked the estimate. */
  private String lockedByUserId;
  private String userId;
  private String shopId;
  private List<PurchaseItem> items;
  private BigDecimal subTotal;
  private BigDecimal taxTotal;
  private BigDecimal sgstAmount; // Calculated SGST amount
  private BigDecimal cgstAmount; // Calculated CGST amount
  /** IGST, charged instead of SGST + CGST when the supply crosses a state border. */
  private BigDecimal igstAmount;
  /**
   * Whether this sale was billed as an interstate supply.
   *
   * <p>Recorded at checkout rather than worked out again at filing time, because the return has
   * to say what the invoice said. The customer's registration can change, and a bill already
   * handed over cannot; re-deriving this later would report one thing while the paper in the
   * customer's file says another.
   *
   * <p>Null on every sale made before this was captured. Those were billed as local supplies
   * whatever their customer's state, and are reported the way they were billed.
   */
  private Boolean interstate;
  private BigDecimal discountTotal;
  private BigDecimal saleAdditionalDiscountTotal;
  /**
   * Charges the shop adds to the bill on top of the goods, before GST: a delivery charge and any
   * other charge (packing, a service charge). Null on every bill made before these existed, which
   * reads as no charge. Entered while the bill is open; a completed bill never changes.
   */
  private BigDecimal deliveryCharge;
  private BigDecimal otherCharges;
  /**
   * How GST is charged on each charge ({@link ChargeGst}): none, at the items' rates, or a fixed
   * rate. Null = not chosen on this bill, so the shop's remembered choice applied.
   */
  private ChargeGst deliveryChargeGst;
  private ChargeGst otherChargesGst;
  /**
   * GST on both charges together. Already inside {@code cgstAmount}/{@code sgstAmount}/
   * {@code igstAmount} and {@code taxTotal}; kept so the goods' GST can be read back as
   * {@code taxTotal - chargesTax}. Null or zero = none.
   */
  private BigDecimal chargesTax;
  private BigDecimal grandTotal;
  /** Margin breakdown: total cost (inventory cost price × quantities). */
  private BigDecimal totalCost;
  /** Revenue before tax (taxable value): subTotal − additionalDiscountTotal. */
  private BigDecimal revenueBeforeTax;
  /** Revenue after tax (total amount received): grandTotal. */
  private BigDecimal revenueAfterTax;
  /** Total profit: revenueBeforeTax − totalCost. */
  private BigDecimal totalProfit;
  /** Overall margin percentage: (totalProfit / revenueBeforeTax) × 100. */
  private BigDecimal marginPercent;
  private Instant soldAt;
  private boolean valid;
  private String paymentMethod;
  /** Cash leg at checkout completion (split payment). */
  private BigDecimal cashAmount;
  /** Online leg at checkout completion (split payment). */
  private BigDecimal onlineAmount;
  /** Credit leg at checkout completion (customer due). */
  private BigDecimal creditAmount;
  /**
   * What the customer handed over for the counter's cash leg, when the cashier entered it. Null =
   * not entered (exact cash). Record only: the cash leg above stays what the bill took.
   */
  private BigDecimal cashReceived;
  /** cashReceived minus the counter's cash due, handed back; null when cashReceived is null. */
  private BigDecimal changeReturned;
  private PurchaseStatus status;
  /**
   * True once this completed cafe bill's recipe use was taken off ingredient stock (written with
   * its {@code cafe_recipe_consumptions} record). Null on every other bill and on bills from before
   * recipes: read as not deducted.
   */
  private Boolean stockDeducted;
  /** Failed recipe deductions of this bill; at 3 the catch-up leaves it out. Null = none. */
  private Integer recipeAttempts;
  private String customerId;
  /** The loyalty member matched to this bill, and the customer it was matched for. */
  private String loyaltyMemberId;
  private String loyaltyCustomerId;
  private String loyaltyMatchedBy;
  private Integer loyaltyPointsEarned;
  /** The member's balance right after this bill. */
  private Integer loyaltyBalance;
  private String customerName; // Used when only name is provided without phone
  /** Daily order token (cafe vertical). */
  private String tokenNo;

  /** Dine-in table, free text. There is no table registry. */
  private String tableLabel;

  /**
   * Set on a bill that a QR table session opened (cafe_table_groups id). Such a bill belongs to the
   * shop, not to the cashier who pressed the first KOT: any shop user may open and settle it. Null
   * on every other bill, which stays with its user.
   */
  private String cafeTableGroupId;

  /**
   * Cafe kitchen punches against this cart, in the order they were pressed.
   *
   * <p>Embedded, and written by {@code CafeCartPuncher} (reached from {@code plugins/cafe} through
   * {@code CafeCartPunchPort}) as raw BSON, so
   * that a punch and the line advance it caused are one atomic operation: there is no
   * {@code MongoTransactionManager} here, and a crash between two writes would advance the lines
   * while losing the deltas forever.
   *
   * <p>It must be a mapped property and not merely a key the raw pipeline invents: {@code
   * MongoRepository.save} is a full-document replace, so an unmapped array is silently dropped by
   * every ordinary save of this document. Three things rest on it surviving: the claim's {@code
   * $ne} idempotency, a replay's deltas (which are read off this record, never off the
   * already-advanced lines), and a ticket's round number, which is this list's index of the punch
   * plus one.
   *
   * <p>Left null rather than initialised to an empty list: a grocery, medical or sports bill
   * should carry no cafe key at all.
   */
  private List<CafeKotPunch> cafeKotPunches;

  private Instant createdAt;
  private Instant updatedAt;
}

