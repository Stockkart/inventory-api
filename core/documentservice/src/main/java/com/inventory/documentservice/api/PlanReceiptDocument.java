package com.inventory.documentservice.api;

import java.util.List;
import lombok.Builder;

/**
 * A plan payment receipt as plain, already formatted text, so documentservice never depends on the
 * plan module. Rendered by {@link PlanReceiptDocuments}. The template decides and computes nothing;
 * a null field is left out of the page.
 *
 * @param receiptNumber e.g. {@code SKR/2026-27/000123}
 * @param shopName billed-to shop name; null means not printed
 * @param gstin the shop's GSTIN; null means not printed
 * @param phone the shop's phone; null means not printed
 * @param paidOn e.g. {@code 4 Dec 2026, 12:41 AM}; null means not printed
 * @param method how it was paid, e.g. {@code UPI (Razorpay)}
 * @param transactionId the gateway payment id; null means not printed (wallet payments have none)
 * @param lines the bought items
 * @param totals the totals rows, ending with the strong "Total paid" row
 * @param refundedText e.g. {@code Refunded ₹2.50 on 5 Dec 2026}; null means no refund
 * @param showGstNote whether to print "Amounts include GST."
 */
@Builder
public record PlanReceiptDocument(
    String receiptNumber,
    String shopName,
    String gstin,
    String phone,
    String paidOn,
    String method,
    String transactionId,
    List<Line> lines,
    List<Total> totals,
    String refundedText,
    boolean showGstNote) {

  /** One bought item: its name, an optional line under it, and its figures. */
  public record Line(String name, String sub, String quantity, String price, String discount, String amount) {}

  /** One row of the totals block; {@code strong} marks the Total paid row. */
  public record Total(String label, String value, boolean strong) {}
}
