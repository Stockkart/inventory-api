package com.inventory.documentservice.api;

/**
 * How a shop's payslip looks (payslip-template T3), with every choice already resolved: the
 * renderer applies it as it is. {@link #DEFAULT} prints today's payslip.
 *
 * <p>The pictures are left out of {@link #toString()}: they are long data URIs.
 *
 * @param layout {@code STANDARD} (earnings and deductions side by side) or {@code COMPACT} (one
 *     column, the day counts on one line)
 * @param accentColor {@code #RRGGBB} for the header band, table headings and the net pay box;
 *     {@code null} = the grey of today's payslip
 * @param sections which parts are printed
 * @param title e.g. {@code Payslip}; printed as "Payslip for April 2025"
 * @param headerNote printed under the header; {@code null} = none
 * @param footerNote printed in the footer; {@code null} = none
 * @param logo the shop's bill logo, or {@code null}
 * @param logoPosition {@code LEFT}, {@code CENTER} or {@code RIGHT}, as on the bill
 * @param logoSize {@code SMALL}, {@code MEDIUM} or {@code LARGE}, as on the bill
 * @param signature printed above "Authorised Signatory", or {@code null}
 * @param signatureSize {@code SMALL}, {@code MEDIUM} or {@code LARGE}, as on the bill
 */
public record PayslipLook(
    String layout,
    String accentColor,
    Sections sections,
    String title,
    String headerNote,
    String footerNote,
    InvoiceBrandingView.Image logo,
    String logoPosition,
    String logoSize,
    InvoiceBrandingView.Image signature,
    String signatureSize) {

  /** Today's payslip: Standard, grey, today's sections, title "Payslip", no notes or pictures. */
  public static final PayslipLook DEFAULT = new PayslipLook(
      "STANDARD", null, Sections.DEFAULT, "Payslip", null, null, null, null, null, null, null);

  @Override
  public String toString() {
    return "PayslipLook(layout=" + layout
        + ", accentColor=" + accentColor
        + ", sections=" + sections
        + ", title=" + title
        + ", logo=" + (logo != null)
        + ", signature=" + (signature != null) + ")";
  }

  /**
   * Which parts are printed.
   *
   * @param bankAccount the payment method and the last 4 digits of the account
   * @param statutoryIds UAN and ESI number
   * @param dayCounts the paid-days breakdown
   * @param amountInWords net pay in words
   */
  public record Sections(
      boolean shopAddress,
      boolean designation,
      boolean joinDate,
      boolean bankAccount,
      boolean statutoryIds,
      boolean dayCounts,
      boolean employerContributions,
      boolean advanceBalance,
      boolean amountInWords,
      boolean paymentNote) {

    /** Today's sections shown; join date and bank account hidden (P5). */
    public static final Sections DEFAULT =
        new Sections(true, true, false, false, true, true, true, true, true, true);
  }
}
