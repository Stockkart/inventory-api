package com.inventory.plan.service.receipt;

import java.util.List;

/**
 * Everything the receipt template prints, already formatted as text. The template decides nothing
 * and computes nothing; null fields are left out of the page.
 */
public record PlanReceiptView(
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

  /** One bought item: its name, a line under it, and its figures. */
  public record Line(String name, String sub, String quantity, String price, String discount, String amount) {}

  /** One row of the totals block; {@code strong} marks the Total paid row. */
  public record Total(String label, String value, boolean strong) {}
}
