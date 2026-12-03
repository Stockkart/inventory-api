package com.inventory.hr.service.payroll;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.SalaryStructure;
import com.inventory.hr.domain.model.enums.EarningKind;
import com.inventory.hr.domain.model.enums.PayType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Salary structure arithmetic (salary-structure S1–S4), pure.
 *
 * <ul>
 *   <li>A yearly CTC is paid as CTC ÷ 12 a month ({@link #monthlyRate}); the employer's PF and ESI
 *       come out of it once those exist (phase 3).
 *   <li>The structure used for a month is the employee's own (on the salary revision), else the
 *       shop's when it is switched on, else none ({@link #effective}). A daily wage has none.
 *   <li>{@link #split} turns the month's pay into Basic, HRA, each fixed allowance and the Special
 *       allowance. Every part shrinks by the same share of the month as the pay itself (paid days ÷
 *       per-day basis); Special takes the rest, so the parts always add up to the pay exactly.
 *   <li>A structure does not fit when its Basic, HRA and allowances for a whole month come to more
 *       than the month's salary; then the pay stays one line and the run warns.
 * </ul>
 */
public final class SalaryStructures {

  public static final int MAX_ALLOWANCES = 10;
  public static final int MAX_ALLOWANCE_NAME = 40;
  static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  static final BigDecimal TWELVE = BigDecimal.valueOf(12);
  static final BigDecimal MAX_ALLOWANCE = new BigDecimal("10000000");

  private SalaryStructures() {}

  /** The month's salary: a yearly CTC ÷ 12 (to the paisa), any other amount as it is. */
  public static BigDecimal monthlyRate(PayType payType, BigDecimal amount) {
    if (amount == null) {
      return BigDecimal.ZERO;
    }
    return payType == PayType.ANNUAL ? amount.divide(TWELVE, 2, RoundingMode.HALF_UP) : amount;
  }

  /** The employee's own structure, else the shop's when on, else null; never for a daily wage. */
  public static SalaryStructure effective(PayType payType, SalaryStructure own,
      SalaryStructure shop) {
    if (payType == PayType.DAILY) {
      return null;
    }
    if (own != null) {
      return own;
    }
    return shop != null && Boolean.TRUE.equals(shop.getEnabled()) ? shop : null;
  }

  /** Basic, HRA and the allowances of a whole month; Special is the rest. */
  public record Parts(BigDecimal basic, BigDecimal hra, List<BigDecimal> allowances,
      BigDecimal special) {}

  /** The whole-month parts of {@code monthlyRate}; null when the fixed parts exceed it. */
  public static Parts fullMonth(SalaryStructure s, BigDecimal monthlyRate) {
    BigDecimal basic = share(monthlyRate, s.getBasicPercent());
    BigDecimal hra = share(basic, s.getHraPercent());
    List<BigDecimal> allowances = new ArrayList<>();
    BigDecimal fixed = basic.add(hra);
    for (SalaryStructure.Allowance a : nonNull(s.getAllowances())) {
      BigDecimal amount = paise(a.getAmount());
      allowances.add(amount);
      fixed = fixed.add(amount);
    }
    BigDecimal special = monthlyRate.subtract(fixed);
    return special.signum() < 0 ? null : new Parts(basic, hra, allowances, special);
  }

  /**
   * {@code base} (the month's pay after loss of pay) as structure lines, or null when the
   * structure does not fit {@code monthlyRate}. {@code base} = monthlyRate × share, the same share
   * applied to each part; Special = base − the others, so nothing is lost to rounding.
   */
  public static List<PayrollLine.EarningItem> split(SalaryStructure s, BigDecimal monthlyRate,
      BigDecimal base) {
    Parts full = fullMonth(s, monthlyRate);
    if (full == null || monthlyRate.signum() <= 0) {
      return null;
    }
    List<PayrollLine.EarningItem> items = new ArrayList<>();
    BigDecimal basic = scaled(full.basic(), base, monthlyRate);
    BigDecimal hra = scaled(full.hra(), base, monthlyRate);
    BigDecimal used = basic.add(hra);
    List<PayrollLine.EarningItem> allowanceItems = new ArrayList<>();
    List<SalaryStructure.Allowance> allowances = nonNull(s.getAllowances());
    for (int i = 0; i < allowances.size(); i++) {
      BigDecimal amount = scaled(full.allowances().get(i), base, monthlyRate);
      used = used.add(amount);
      allowanceItems.add(new PayrollLine.EarningItem(EarningKind.ALLOWANCE,
          allowances.get(i).getName().trim(), amount));
    }
    BigDecimal special = base.subtract(used);
    if (special.signum() < 0) {
      // a paisa of rounding: Basic gives it back, the total stays the pay
      basic = basic.add(special);
      special = BigDecimal.ZERO;
    }
    items.add(new PayrollLine.EarningItem(EarningKind.BASIC, "Basic", basic));
    if (hra.signum() > 0) {
      items.add(new PayrollLine.EarningItem(EarningKind.HRA, "HRA", hra));
    }
    items.addAll(allowanceItems);
    if (special.signum() > 0) {
      items.add(new PayrollLine.EarningItem(EarningKind.SPECIAL_ALLOWANCE, "Special allowance",
          special));
    }
    return items;
  }

  /**
   * The shape rules (settings and revisions): Basic 1–100 % of the salary, HRA 0–100 % of Basic,
   * Basic and HRA together at most the salary, up to 10 allowances with a name (1–40 characters,
   * each name once) and an amount above 0, in rupees and paise.
   */
  public static void validate(SalaryStructure s) {
    if (s == null) {
      return;
    }
    Integer basic = s.getBasicPercent();
    if (basic == null || basic < 1 || basic > 100) {
      throw new ValidationException("Basic must be from 1 to 100 percent of the salary");
    }
    int hra = s.getHraPercent() == null ? 0 : s.getHraPercent();
    if (hra < 0 || hra > 100) {
      throw new ValidationException("HRA must be from 0 to 100 percent of Basic");
    }
    if (basic * (100 + hra) > 100 * 100) {
      throw new ValidationException("Basic and HRA together cannot be more than the salary");
    }
    List<SalaryStructure.Allowance> allowances = nonNull(s.getAllowances());
    if (allowances.size() > MAX_ALLOWANCES) {
      throw new ValidationException("At most " + MAX_ALLOWANCES + " allowances");
    }
    Set<String> names = new HashSet<>();
    for (SalaryStructure.Allowance a : allowances) {
      String name = a == null || a.getName() == null ? "" : a.getName().trim();
      if (name.isEmpty() || name.length() > MAX_ALLOWANCE_NAME) {
        throw new ValidationException("Each allowance needs a name of up to "
            + MAX_ALLOWANCE_NAME + " characters");
      }
      if (!names.add(name.toLowerCase(Locale.ROOT))) {
        throw new ValidationException("Two allowances are called " + name);
      }
      BigDecimal amount = a.getAmount();
      if (amount == null || amount.signum() <= 0 || amount.compareTo(MAX_ALLOWANCE) > 0
          || amount.stripTrailingZeros().scale() > 2) {
        throw new ValidationException(name + " must be more than 0, in rupees and paise");
      }
    }
  }

  /** The structure as stored: names trimmed, HRA 0 when none, shop {@code enabled} kept. */
  public static SalaryStructure normalised(SalaryStructure s) {
    if (s == null) {
      return null;
    }
    List<SalaryStructure.Allowance> allowances = new ArrayList<>();
    for (SalaryStructure.Allowance a : nonNull(s.getAllowances())) {
      allowances.add(new SalaryStructure.Allowance(a.getName().trim(), paise(a.getAmount())));
    }
    return new SalaryStructure(s.getEnabled(), s.getBasicPercent(),
        s.getHraPercent() == null ? 0 : s.getHraPercent(), allowances);
  }

  private static BigDecimal share(BigDecimal amount, Integer percent) {
    if (percent == null || percent <= 0) {
      return BigDecimal.ZERO;
    }
    return amount.multiply(BigDecimal.valueOf(percent)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
  }

  /** {@code part} × base ÷ monthlyRate, to the paisa. */
  private static BigDecimal scaled(BigDecimal part, BigDecimal base, BigDecimal monthlyRate) {
    return part.multiply(base).divide(monthlyRate, 2, RoundingMode.HALF_UP);
  }

  private static BigDecimal paise(BigDecimal v) {
    return v == null ? BigDecimal.ZERO : v.setScale(2, RoundingMode.HALF_UP);
  }

  private static <T> List<T> nonNull(List<T> list) {
    return list == null ? List.of() : list;
  }
}
