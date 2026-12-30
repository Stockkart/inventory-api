package com.inventory.hr.domain.model.enums;

/**
 * The payslip's colour for the header band, table headings and the net pay box (payslip-template
 * P4). The only place the colours are written down.
 */
public enum PayslipAccent {
  /** Today's payslip: black and light grey (default). */
  GREY(null),
  NAVY("#1F3A68"),
  GREEN("#1E6B3A"),
  MAROON("#7A1F2B"),
  PURPLE("#5B2A86");

  private final String hex;

  PayslipAccent(String hex) {
    this.hex = hex;
  }

  /** {@code #RRGGBB}; null for {@link #GREY}, which keeps today's colours. */
  public String hex() {
    return hex;
  }
}
