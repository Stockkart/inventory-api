package com.inventory.taxation.rest.dto;

import java.math.BigDecimal;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The GST rates the rate notifications allow for an HSN, offered as choices on the stock-in row.
 * Empty {@code rates} when the HSN is not in the table; the row's CGST and SGST stay typed by hand.
 * {@code known} says whether the code is in the official GST HSN list, which product entry
 * requires.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class HsnGstRatesResponse {
  /** The HSN as asked. */
  private String hsn;
  /** The code in the table that answered (the HSN itself, or its six- or four-digit parent). */
  private String matchedHsn;
  private List<Option> rates;
  /** Which notification entries the rates come from. */
  private String ref;
  /** The HSN, as digits, is exactly a 4, 6 or 8 digit entry of the official GST HSN list. */
  private boolean known;
  /** The official description of exactly that entry; null when the code is not known. */
  private String description;

  /** One rate, split into the CGST and SGST the row stores. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Option {
    private BigDecimal gstRate;
    private BigDecimal cgst;
    private BigDecimal sgst;
  }
}
