package com.inventory.hr.service.payroll;

import com.inventory.hr.domain.model.enums.ProfessionalTaxState;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * PF, ESI and professional tax rates with the dates they start (statutory T1). A month uses the
 * rates in force on the last day of its salary month; a date before the first entry uses the
 * first. To change a rate, add an entry with its start date and keep the old ones, so months
 * already worked out keep their numbers when recalculated.
 *
 * <p>Sources (Dec 2026): EPF wage ceiling ₹15,000 → ₹25,000 from 17 Sep 2026 (S.O. 5109(E));
 * ESI 0.75 % / 3.25 % from 1 Jul 2019, wage limit ₹21,000, no employee share at an average daily
 * wage of ₹176 or less; Karnataka PT ₹200 a month from ₹25,000, ₹300 in February from 1 Apr 2025;
 * Maharashtra PT ₹175 above ₹7,500 and ₹200 above ₹10,000 (₹300 in February).
 */
public final class StatutoryRates {

  private StatutoryRates() {}

  /** PF: percentages of PF wages up to {@code ceiling}; pension is the employer's EPS part. */
  public record Pf(LocalDate from, BigDecimal ceiling, BigDecimal employeePercent,
      BigDecimal employerPercent, BigDecimal pensionPercent) {}

  /**
   * ESI: covers people whose month's salary is at most {@code ceiling}; no employee share when
   * the average daily wage is at most {@code exemptDailyWage}.
   */
  public record Esi(LocalDate from, BigDecimal ceiling, BigDecimal employeePercent,
      BigDecimal employerPercent, BigDecimal exemptDailyWage) {}

  /** One professional tax slab: a month's pay from {@code minGross} on pays {@code amount}. */
  public record PtSlab(BigDecimal minGross, BigDecimal amount, BigDecimal februaryAmount) {}

  /** A state's slabs from {@code from}, lowest first; below the first slab nothing is due. */
  public record Pt(LocalDate from, List<PtSlab> slabs) {}

  static final List<Pf> PF = List.of(
      new Pf(LocalDate.of(2014, 9, 1), new BigDecimal("15000"), new BigDecimal("12"),
          new BigDecimal("12"), new BigDecimal("8.33")),
      new Pf(LocalDate.of(2026, 9, 17), new BigDecimal("25000"), new BigDecimal("12"),
          new BigDecimal("12"), new BigDecimal("8.33")));

  static final List<Esi> ESI = List.of(
      new Esi(LocalDate.of(2019, 7, 1), new BigDecimal("21000"), new BigDecimal("0.75"),
          new BigDecimal("3.25"), new BigDecimal("176")));

  static final Map<ProfessionalTaxState, List<Pt>> PT = Map.of(
      ProfessionalTaxState.KARNATAKA, List.of(
          new Pt(LocalDate.of(2023, 4, 1), List.of(
              slab("25000", "200", "200"))),
          new Pt(LocalDate.of(2025, 4, 1), List.of(
              slab("25000", "200", "300")))),
      ProfessionalTaxState.MAHARASHTRA, List.of(
          new Pt(LocalDate.of(2023, 3, 1), List.of(
              slab("7500.01", "175", "175"),
              slab("10000.01", "200", "300")))));

  public static Pf pf(LocalDate on) {
    return inForce(PF, on, Pf::from);
  }

  public static Esi esi(LocalDate on) {
    return inForce(ESI, on, Esi::from);
  }

  /** The state's slabs on {@code on}; null for no state. */
  public static Pt pt(ProfessionalTaxState state, LocalDate on) {
    return state == null ? null : inForce(PT.get(state), on, Pt::from);
  }

  /** The professional tax on a month's pay; February has its own amount. */
  public static BigDecimal ptAmount(Pt pt, BigDecimal gross, boolean february) {
    BigDecimal due = BigDecimal.ZERO;
    if (pt == null || gross == null) {
      return due;
    }
    for (PtSlab s : pt.slabs()) {
      if (gross.compareTo(s.minGross()) >= 0) {
        due = february ? s.februaryAmount() : s.amount();
      }
    }
    return due;
  }

  private static PtSlab slab(String minGross, String amount, String february) {
    return new PtSlab(new BigDecimal(minGross), new BigDecimal(amount), new BigDecimal(february));
  }

  /** The last entry starting on or before {@code on}; the first when {@code on} is earlier. */
  private static <T> T inForce(List<T> entries, LocalDate on,
      java.util.function.Function<T, LocalDate> from) {
    T found = entries.get(0);
    for (T e : entries) {
      if (!from.apply(e).isAfter(on)) {
        found = e;
      }
    }
    return found;
  }
}
