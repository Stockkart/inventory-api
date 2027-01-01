package com.inventory.documentservice.domain;

import com.inventory.documentservice.api.PrinterType;

/**
 * Logical document families that share printer layouts but use different
 * Thymeleaf template bases. Extensible for future document types (debit notes, etc.).
 */
public enum DocumentTemplateFamily {
  INVOICE("invoice/invoice", "invoice/invoice-dotmatrix", "invoice/invoice-thermal-3inch"),
  CREDIT_NOTE(
      "credit-note/credit-note",
      "credit-note/credit-note-dotmatrix",
      "credit-note/credit-note-thermal-3inch"),

  /**
   * A KOT is always a ticket — there is no A4 kitchen order — so every printer type maps to the
   * one thermal template. The repetition satisfies the three-argument constructor; it is not a
   * copy-paste mistake.
   */
  KOT("kot/kot-thermal-3inch", "kot/kot-thermal-3inch", "kot/kot-thermal-3inch");

  private final String normalTemplate;
  private final String dotMatrixTemplate;
  private final String thermalTemplate;

  DocumentTemplateFamily(String normalTemplate, String dotMatrixTemplate, String thermalTemplate) {
    this.normalTemplate = normalTemplate;
    this.dotMatrixTemplate = dotMatrixTemplate;
    this.thermalTemplate = thermalTemplate;
  }

  public String templateFor(PrinterType printerType) {
    PrinterType resolved = printerType != null ? printerType : PrinterType.NORMAL;
    return switch (resolved) {
      case DOT_MATRIX -> dotMatrixTemplate;
      // One receipt template for both rolls: the 2-inch one only adds narrowRoll styles to it.
      case THERMAL_3INCH, THERMAL_2INCH -> thermalTemplate;
      case NORMAL -> normalTemplate;
    };
  }
}
