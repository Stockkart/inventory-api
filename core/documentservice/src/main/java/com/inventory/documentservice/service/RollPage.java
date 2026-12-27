package com.inventory.documentservice.service;

import java.util.Locale;

/** The page a bill takes on a 3-inch thermal roll. */
final class RollPage {

  /** Far beyond any real bill (a PDF page stops near 5080mm), so measuring never paginates. */
  static final float MAX_BILL_MM = 5000f;

  private RollPage() {}

  /** {@code html} with its page set to 72mm by {@code heightMm}; margins stay the template's. */
  static String sized(String html, float heightMm) {
    String rule = String.format(Locale.ROOT, "<style>@page { size: 72mm %.1fmm; }</style>", heightMm);
    return html.replace("</head>", rule + "</head>");
  }
}
