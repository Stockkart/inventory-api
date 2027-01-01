package com.inventory.documentservice.api;

/**
 * Supported printer layouts. Each type maps to a Thymeleaf template within a document family
 * (invoice, credit note, …); the template paths live with the renderers, in
 * {@code DocumentTemplateFamily#templateFor}.
 */
public enum PrinterType {
  /** Standard A4 (laser/inkjet). */
  NORMAL,

  /** Compact monospace layout on A4 for dot-matrix printers. */
  DOT_MATRIX,

  /** 3-inch (80mm) thermal receipt roll, which prints 72mm wide. */
  THERMAL_3INCH(72),

  /** 2-inch (58mm) thermal receipt roll, which prints 48mm wide. */
  THERMAL_2INCH(48);

  private final int rollWidthMm;

  PrinterType() {
    this(0);
  }

  PrinterType(int rollWidthMm) {
    this.rollWidthMm = rollWidthMm;
  }

  /** How wide a receipt roll prints, in millimetres; 0 for a printer that takes sheets. */
  public int rollWidthMm() {
    return rollWidthMm;
  }

  /** Whether this printer feeds a receipt roll rather than sheets. */
  public boolean isRoll() {
    return rollWidthMm > 0;
  }

  /**
   * Resolve a request string to a printer type. Unknown or blank values fall back to {@link #NORMAL}.
   */
  public static PrinterType from(String value) {
    if (value == null || value.isBlank()) {
      return NORMAL;
    }
    String normalized = value.trim();
    for (PrinterType type : values()) {
      if (type.name().equalsIgnoreCase(normalized)) {
        return type;
      }
    }
    return NORMAL;
  }
}
