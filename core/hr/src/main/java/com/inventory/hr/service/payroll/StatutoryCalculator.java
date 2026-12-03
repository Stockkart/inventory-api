package com.inventory.hr.service.payroll;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.SalaryStructure;
import com.inventory.hr.domain.model.StatutorySettings;
import com.inventory.hr.domain.model.enums.DeductionKind;
import com.inventory.hr.domain.model.enums.EarningKind;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.domain.model.enums.ProfessionalTaxState;
import com.inventory.hr.utils.HrMoneyUtils;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * PF, ESI and professional tax of one payroll line (statutory T2–T4). Pure, like {@link
 * PayrollCalculator}.
 *
 * <ul>
 *   <li><b>PF wages</b>: Basic, but never less than half of the month's pay (labour codes, 50 %
 *       wages rule); without a split, the whole pay. Overtime, off-day work and bonus are left
 *       out. Employee and employer each pay 12 % of PF wages up to the ceiling, to the nearest
 *       rupee; 8.33 % of it is the employer's pension (EPS) part, the rest goes to PF.
 *   <li><b>ESI</b>: covers a person whose full month's salary at the start of the contribution
 *       half-year (1 April, 1 October) is within the limit, until that half-year ends. Employee
 *       0.75 % and employer 3.25 % of the month's pay without bonus, each rounded up to the next
 *       rupee; no employee share at an average daily wage of ₹176 or less.
 *   <li><b>Professional tax</b>: the state's slab on the month's gross pay; February has its own
 *       amount.
 *   <li><b>Yearly CTC</b>: the employer's PF and ESI come out of the CTC before it is divided by
 *       12 ({@link #ctcMonthly}).
 * </ul>
 */
public final class StatutoryCalculator {

  static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  static final BigDecimal TWELVE = BigDecimal.valueOf(12);
  static final BigDecimal TWENTY_SIX = BigDecimal.valueOf(26);
  static final BigDecimal HALF = new BigDecimal("0.5");
  static final MathContext MC = MathContext.DECIMAL64;

  /** The month's pay for days (what PF wages are taken from). */
  static final Set<EarningKind> PAY_PARTS = Set.of(EarningKind.BASE, EarningKind.BASIC,
      EarningKind.HRA, EarningKind.ALLOWANCE, EarningKind.SPECIAL_ALLOWANCE);

  private StatutoryCalculator() {}

  /**
   * Which of PF, ESI and professional tax are on for this person (shop switch and not opted
   * out), with the rates in force on {@code on}. ESI here is only "on"; whether it covers the
   * person is {@link #esiCovers}.
   */
  public record Context(boolean pf, boolean esi, ProfessionalTaxState ptState,
      StatutoryRates.Pf pfRates, StatutoryRates.Esi esiRates, StatutoryRates.Pt ptRates,
      boolean february) {

    public boolean any() {
      return pf || esi || ptState != null;
    }
  }

  public static Context context(HrSettings settings, Employee employee, LocalDate on) {
    StatutorySettings s = settings != null ? settings.getStatutory() : null;
    Employee.Statutory p = employee != null ? employee.getStatutory() : null;
    boolean pf = s != null && Boolean.TRUE.equals(s.getPfEnabled())
        && !(p != null && Boolean.TRUE.equals(p.getPfOptOut()));
    boolean esi = s != null && Boolean.TRUE.equals(s.getEsiEnabled())
        && !(p != null && Boolean.TRUE.equals(p.getEsiOptOut()));
    ProfessionalTaxState pt = s != null && Boolean.TRUE.equals(s.getPtEnabled())
        && !(p != null && Boolean.TRUE.equals(p.getPtExempt())) ? s.getPtState() : null;
    return new Context(pf, esi, pt, StatutoryRates.pf(on), StatutoryRates.esi(on),
        StatutoryRates.pt(pt, on), on.getMonth() == Month.FEBRUARY);
  }

  /** The share of the month's pay PF is worked out on: Basic %, at least half; 1 without split. */
  public static BigDecimal pfShare(SalaryStructure structure) {
    if (structure == null || structure.getBasicPercent() == null) {
      return BigDecimal.ONE;
    }
    BigDecimal basic = BigDecimal.valueOf(structure.getBasicPercent()).divide(HUNDRED, MC);
    return basic.max(HALF);
  }

  /**
   * A yearly CTC's month (statutory T6): M such that 12 × (M + employer PF on M + employer ESI on
   * M) = CTC, for a whole month. Employer PF = 12 % × min(pfShare × M, ceiling); employer ESI =
   * 3.25 % × M when {@code esi}. Both pieces are linear, so M is exact before the paise rounding
   * (down, so the year never comes to more than the CTC by the rounding).
   */
  public static BigDecimal ctcMonthly(BigDecimal ctc, BigDecimal pfShare, boolean pf,
      boolean esi, StatutoryRates.Pf pfRates, StatutoryRates.Esi esiRates) {
    BigDecimal target = HrMoneyUtils.nz(ctc).divide(TWELVE, MC);
    if (!pf && !esi) {
      return target.setScale(2, RoundingMode.HALF_UP);
    }
    BigDecimal e = esi ? esiRates.employerPercent().divide(HUNDRED, MC) : BigDecimal.ZERO;
    BigDecimal p = pf ? pfRates.employerPercent().divide(HUNDRED, MC) : BigDecimal.ZERO;
    BigDecimal m = target.divide(BigDecimal.ONE.add(e).add(p.multiply(pfShare, MC)), MC);
    if (pf && pfShare.multiply(m, MC).compareTo(pfRates.ceiling()) > 0) {
      // above the ceiling the employer's PF is a fixed 12 % of the ceiling
      m = target.subtract(p.multiply(pfRates.ceiling(), MC))
          .divide(BigDecimal.ONE.add(e), MC);
    }
    return m.max(BigDecimal.ZERO).setScale(2, RoundingMode.DOWN);
  }

  /** ESI covers a full month's salary (daily wage × 26) within the limit. */
  public static boolean esiCovers(BigDecimal fullMonth, StatutoryRates.Esi rates) {
    return fullMonth != null && fullMonth.signum() > 0
        && fullMonth.compareTo(rates.ceiling()) <= 0;
  }

  /** 1 April or 1 October on or before {@code on}: the start of its ESI contribution half-year. */
  public static LocalDate halfYearStart(LocalDate on) {
    if (on.getMonthValue() >= 10) {
      return LocalDate.of(on.getYear(), 10, 1);
    }
    if (on.getMonthValue() >= 4) {
      return LocalDate.of(on.getYear(), 4, 1);
    }
    return LocalDate.of(on.getYear() - 1, 10, 1);
  }

  /** The line's statutory amounts and the employee's deduction lines. */
  public record Amounts(PayrollLine.Statutory statutory,
      List<PayrollLine.DeductionItem> deductions, BigDecimal employeeTotal) {

    static final Amounts NONE = new Amounts(null, List.of(), BigDecimal.ZERO);
  }

  /**
   * The month's PF, ESI and professional tax.
   *
   * @param esiCovered ESI is on and covers the person this half-year ({@link #esiCovers})
   * @param payType the month's pay type (for the average daily wage)
   * @param monthlyRate the month's salary (daily wage for a daily rate)
   * @param earnings every earning line of the month, bonus included
   * @param gross the month's gross pay
   */
  public static Amounts amounts(Context c, boolean esiCovered, PayType payType,
      BigDecimal monthlyRate, List<PayrollLine.EarningItem> earnings, BigDecimal gross) {
    if (c == null || !c.any()) {
      return Amounts.NONE;
    }
    BigDecimal pay = BigDecimal.ZERO;
    BigDecimal basic = BigDecimal.ZERO;
    BigDecimal bonus = BigDecimal.ZERO;
    boolean split = false;
    for (PayrollLine.EarningItem e : earnings) {
      BigDecimal a = HrMoneyUtils.nz(e.getAmount());
      if (PAY_PARTS.contains(e.getKind())) {
        pay = pay.add(a);
      }
      if (e.getKind() == EarningKind.BASIC) {
        basic = basic.add(a);
        split = true;
      }
      if (e.getKind() == EarningKind.BONUS) {
        bonus = bonus.add(a);
      }
    }
    BigDecimal g = HrMoneyUtils.nz(gross);
    List<PayrollLine.DeductionItem> deductions = new ArrayList<>();
    PayrollLine.Statutory s = new PayrollLine.Statutory(BigDecimal.ZERO, BigDecimal.ZERO,
        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
        BigDecimal.ZERO);

    if (c.pf()) {
      BigDecimal half = pay.multiply(HALF).setScale(2, RoundingMode.HALF_UP);
      BigDecimal wages = split ? basic.max(half) : pay;
      s.setPfWages(wages);
      BigDecimal capped = wages.min(c.pfRates().ceiling());
      BigDecimal employee = rupee(percent(capped, c.pfRates().employeePercent()));
      BigDecimal employer = rupee(percent(capped, c.pfRates().employerPercent()));
      BigDecimal pension = rupee(percent(capped, c.pfRates().pensionPercent())).min(employer);
      s.setPfEmployee(employee);
      s.setPfEmployerPension(pension);
      s.setPfEmployerFund(employer.subtract(pension));
      if (employee.signum() > 0) {
        deductions.add(new PayrollLine.DeductionItem(DeductionKind.PF, "Provident fund (PF)",
            employee));
      }
    }

    if (c.esi() && esiCovered) {
      BigDecimal wages = g.subtract(bonus).max(BigDecimal.ZERO);
      s.setEsiWages(wages);
      BigDecimal daily = payType == PayType.DAILY ? HrMoneyUtils.nz(monthlyRate)
          : HrMoneyUtils.nz(monthlyRate).divide(TWENTY_SIX, 2, RoundingMode.HALF_UP);
      boolean employeeExempt = daily.compareTo(c.esiRates().exemptDailyWage()) <= 0;
      BigDecimal employee = employeeExempt ? BigDecimal.ZERO
          : up(percent(wages, c.esiRates().employeePercent()));
      s.setEsiEmployee(employee);
      s.setEsiEmployer(up(percent(wages, c.esiRates().employerPercent())));
      if (employee.signum() > 0) {
        deductions.add(new PayrollLine.DeductionItem(DeductionKind.ESI, "ESI", employee));
      }
    }

    if (c.ptState() != null) {
      BigDecimal pt = StatutoryRates.ptAmount(c.ptRates(), g, c.february()).setScale(2);
      s.setProfessionalTax(pt);
      if (pt.signum() > 0) {
        deductions.add(new PayrollLine.DeductionItem(DeductionKind.PROFESSIONAL_TAX,
            "Professional tax", pt));
      }
    }

    BigDecimal total = BigDecimal.ZERO;
    for (PayrollLine.DeductionItem d : deductions) {
      total = total.add(d.getAmount());
    }
    return new Amounts(s, deductions, total);
  }

  private static BigDecimal percent(BigDecimal amount, BigDecimal percent) {
    return amount.multiply(percent).divide(HUNDRED, MC);
  }

  /** To the nearest rupee, as EPFO works out contributions. */
  private static BigDecimal rupee(BigDecimal amount) {
    return amount.setScale(0, RoundingMode.HALF_UP).setScale(2);
  }

  /** Up to the next rupee, as ESIC works out contributions. */
  private static BigDecimal up(BigDecimal amount) {
    return amount.setScale(0, RoundingMode.CEILING).setScale(2);
  }
}
