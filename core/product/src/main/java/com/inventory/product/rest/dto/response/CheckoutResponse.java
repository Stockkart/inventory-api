package com.inventory.product.rest.dto.response;

import com.inventory.common.constants.ChargeGst;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.model.enums.BillingMode;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class CheckoutResponse {
  String purchaseId;
  String invoiceNo;
  String businessType;
  BillingMode billingMode;
  String userId;
  String shopId;
  List<PurchaseItem> items;
  BigDecimal subTotal;
  BigDecimal taxTotal;
  BigDecimal sgstAmount; // Calculated SGST amount
  BigDecimal cgstAmount; // Calculated CGST amount
  BigDecimal igstAmount; // IGST on an interstate sale, else zero
  Boolean interstate; // true when the sale was billed as an interstate supply
  BigDecimal discountTotal;
  BigDecimal saleAdditionalDiscountTotal; // Total additional discount amount
  /** Delivery charge and other charges the shop added, before GST; null = none. */
  BigDecimal deliveryCharge;
  BigDecimal otherCharges;
  /** The GST choice in force for each charge (bill's own, else the shop's, else default). */
  ChargeGst deliveryChargeGst;
  ChargeGst otherChargesGst;
  /** Where each choice came from: STATED on this bill, SHOP memory, or DEFAULT. */
  String deliveryChargeGstSource;
  String otherChargesGstSource;
  /** GST on the charges, already inside taxTotal and the heads; null = none. */
  BigDecimal chargesTax;
  /** False when the bill carries no GST at all (shop without GSTIN, tax-free billing mode). */
  Boolean taxApplicable;
  BigDecimal grandTotal;
  BigDecimal totalCost;       // Margin: total cost (inventory cost × quantities)
  BigDecimal revenueBeforeTax; // Margin: subTotal − additionalDiscountTotal
  BigDecimal revenueAfterTax;  // Margin: grandTotal (total received including tax)
  BigDecimal totalProfit;     // Margin: revenueBeforeTax − totalCost
  BigDecimal marginPercent;   // Markup on cost: (totalProfit / totalCost) × 100
  String paymentMethod;
  /** Cash the customer handed over, when the cashier entered it; else null. */
  BigDecimal cashReceived;
  /** Change handed back: cashReceived minus the counter's cash due; else null. */
  BigDecimal changeReturned;
  PurchaseStatus status;
  String customerId;
  String customerName;
  String customerAddress;
  String customerPhone;
  String customerPan;
  /** Set when checkout completion creates a customer due in credit ledger. */
  String creditEntryId;
  /** Daily order token for menu-billing verticals (cafe). */
  String tokenNo;
  /** QR table bills only: confirmed prepayments of the session's orders (payments − refunds), else null. */
  BigDecimal prepaidAmount;
  /** QR table bills only: grandTotal − prepaidAmount. Positive: collect; negative: return. */
  BigDecimal balanceDue;
  /** QR table bills only: what the counter still collects, never negative. */
  BigDecimal amountToCollect;
  /** QR table bills only: what goes back to the guest when they prepaid more than the bill; never negative. */
  BigDecimal amountToReturn;
  /** Points this bill earned and the member's balance after it; null without a matched member. */
  Integer loyaltyPointsEarned;
  Integer loyaltyBalance;
}
