package com.inventory.product.api;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.ChargeGstMode;
import com.inventory.common.util.ChargeSpread;
import com.inventory.common.util.GstMath;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GST on the charges a shop adds to a sale bill (delivery, other charges), as lines that can be
 * taxed, posted and reported like the goods.
 *
 * <p>A charge at the items' rates is shared over the bill's rate groups by taxable value (so a
 * ₹50 delivery on a bill that is half 18 % goods and half 0 % goods is ₹25 at 18 % and ₹25 at
 * 0 %) and each share reports under the HSN of that group's first line, the way the goods do. A
 * charge at a fixed rate is one line under the service code for that charge. Where no tax applies
 * (no GSTIN, a tax-free billing mode, no choice or "No GST") there are no lines: the charge is
 * added to the bill plain.
 *
 * <p>Pure: everything it needs is passed in as {@link SaleLine}s (taxable value, rate, HSN), so
 * the same inputs give the same lines at checkout, when the sale is posted, and in the return.
 */
public interface SaleChargeGst {

  /** Goods transport services. */
  String DELIVERY_SAC = "9965";
  /** Other services not elsewhere classified. */
  String OTHER_SAC = "9997";

  enum Kind { DELIVERY, OTHER }

  /** One goods line as the charge sees it: what its GST was worked on, at which rate, under which HSN. */
  record SaleLine(BigDecimal taxable, BigDecimal ratePct, String hsn) {}

  /**
   * One taxed share of a charge. {@code hsnOrSac} is where it reports in GSTR-1. The two intra
   * heads are zero on an interstate sale, where the whole tax is {@code igst}.
   */
  record Line(
      Kind kind,
      BigDecimal taxable,
      BigDecimal ratePct,
      String hsnOrSac,
      BigDecimal cgst,
      BigDecimal sgst,
      BigDecimal igst) {

    public BigDecimal tax() {
      return cgst.add(sgst).add(igst);
    }
  }

  /** Both charges' lines and their totals, ready to add to the bill's heads. */
  record Result(List<Line> lines, BigDecimal cgst, BigDecimal sgst, BigDecimal igst) {

    public static final Result NONE =
        new Result(List.of(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

    public BigDecimal tax() {
      return cgst.add(sgst).add(igst);
    }

    public boolean isEmpty() {
      return lines.isEmpty();
    }
  }

  /**
   * @param items the bill's goods lines, for the items' rates
   * @param taxApplicable false when the bill carries no GST at all (no GSTIN, BASIC billing)
   * @param interstate the sale's own flag, so the charge is taxed under the same head as the goods
   */
  static Result compute(
      List<SaleLine> items,
      boolean taxApplicable,
      boolean interstate,
      BigDecimal deliveryCharge,
      ChargeGst deliveryGst,
      BigDecimal otherCharges,
      ChargeGst otherGst) {
    if (!taxApplicable) {
      return Result.NONE;
    }
    List<Line> lines = new ArrayList<>();
    addLines(lines, Kind.DELIVERY, deliveryCharge, deliveryGst, items, interstate);
    addLines(lines, Kind.OTHER, otherCharges, otherGst, items, interstate);
    if (lines.isEmpty()) {
      return Result.NONE;
    }
    BigDecimal cgst = BigDecimal.ZERO;
    BigDecimal sgst = BigDecimal.ZERO;
    BigDecimal igst = BigDecimal.ZERO;
    for (Line line : lines) {
      cgst = cgst.add(line.cgst());
      sgst = sgst.add(line.sgst());
      igst = igst.add(line.igst());
    }
    return new Result(List.copyOf(lines), cgst, sgst, igst);
  }

  private static void addLines(
      List<Line> out,
      Kind kind,
      BigDecimal amount,
      ChargeGst gst,
      List<SaleLine> items,
      boolean interstate) {
    if (amount == null || amount.signum() <= 0) {
      return;
    }
    BigDecimal charge = amount.setScale(2, RoundingMode.HALF_UP);
    ChargeGstMode mode = ChargeGst.modeOf(gst);
    if (mode == ChargeGstMode.FIXED) {
      if (gst.getRatePct() != null && gst.getRatePct().signum() > 0) {
        out.add(line(kind, charge, gst.getRatePct(), kind == Kind.DELIVERY ? DELIVERY_SAC : OTHER_SAC,
            interstate));
      }
      return;
    }
    if (mode != ChargeGstMode.ITEM_RATES || items == null) {
      return;
    }
    // Rate groups in first-seen order: taxable value and the HSN the share reports under.
    Map<BigDecimal, BigDecimal> taxableByRate = new LinkedHashMap<>();
    Map<BigDecimal, String> hsnByRate = new LinkedHashMap<>();
    for (SaleLine item : items) {
      if (item == null || item.taxable() == null || item.taxable().signum() <= 0) {
        continue;
      }
      BigDecimal rate = (item.ratePct() == null ? BigDecimal.ZERO : item.ratePct()).stripTrailingZeros();
      taxableByRate.merge(rate, item.taxable().setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
      String hsn = item.hsn() == null || item.hsn().isBlank() ? null : item.hsn().trim();
      hsnByRate.putIfAbsent(rate, hsn);
    }
    List<BigDecimal> rates = new ArrayList<>(taxableByRate.keySet());
    List<BigDecimal> shares = ChargeSpread.shares(charge, new ArrayList<>(taxableByRate.values()));
    for (int i = 0; i < rates.size(); i++) {
      if (shares.get(i).signum() > 0) {
        out.add(line(kind, shares.get(i), rates.get(i), hsnByRate.get(rates.get(i)), interstate));
      }
    }
  }

  private static Line line(Kind kind, BigDecimal taxable, BigDecimal rate, String hsnOrSac,
      boolean interstate) {
    if (interstate) {
      return new Line(kind, taxable, rate, hsnOrSac, BigDecimal.ZERO, BigDecimal.ZERO,
          GstMath.taxOnExclusive(taxable, rate));
    }
    GstMath.IntraStateTax halves = GstMath.splitIntraState(taxable, rate);
    return new Line(kind, taxable, rate, hsnOrSac, halves.centralTax(), halves.stateTax(),
        BigDecimal.ZERO);
  }
}
