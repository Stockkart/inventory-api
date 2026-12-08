package com.inventory.taxation.service;

import com.inventory.common.util.HsnCodes;
import com.inventory.taxation.rest.dto.HsnGstRatesResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The GST rates to offer for an HSN on the stock-in row, each already split into the CGST and SGST
 * the row stores. The operator picks one, or types the halves by hand where the HSN is not on file
 * or the goods are an exception the table does not name.
 *
 * <p>It also says whether the code is in the official GST HSN list, with that entry's description,
 * so the row can flag a code product entry will refuse before the operator saves.
 */
@Service
@RequiredArgsConstructor
public class HsnGstRateService {

  private final HsnGstRateMaster hsnGstRateMaster;
  private final HsnSacCatalog hsnSacCatalog;

  public HsnGstRatesResponse ratesFor(String hsn) {
    HsnGstRatesResponse out = hsnGstRateMaster.rateFor(hsn)
        .filter(HsnGstRateMaster.Entry::isAuthoritative)
        .map(entry -> new HsnGstRatesResponse(
            hsn, entry.code(), entry.rates().stream().map(HsnGstRateService::option).toList(),
            entry.ref(), false, null))
        .orElseGet(() -> new HsnGstRatesResponse(hsn, null, List.of(), null, false, null));
    String digits = HsnCodes.digitsOnly(hsn);
    out.setKnown(hsnSacCatalog.isKnown(digits));
    out.setDescription(hsnSacCatalog.exactDescriptionFor(digits).orElse(null));
    return out;
  }

  /** An intra-state rate is charged as two equal halves, so each half is the rate over two. */
  private static HsnGstRatesResponse.Option option(BigDecimal gstRate) {
    BigDecimal half = gstRate.divide(BigDecimal.valueOf(2), 4, RoundingMode.HALF_UP)
        .stripTrailingZeros();
    return new HsnGstRatesResponse.Option(gstRate.stripTrailingZeros(), half, half);
  }
}
