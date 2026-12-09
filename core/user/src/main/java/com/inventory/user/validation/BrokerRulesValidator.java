package com.inventory.user.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.api.SellRight;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Limits on broker rules (spec 2.1, 2.2, 8.2). Each method returns the rule with percentages at scale 2. */
@Component
public class BrokerRulesValidator {

  private static final BigDecimal HUNDRED = new BigDecimal("100");

  public PoolRule pool(PoolRule rule) {
    if (rule == null || rule.marginPct() == null || rule.paymentBonusPct() == null || rule.trainingBonusPct() == null) {
      throw new ValidationException("Margin, payment bonus and training bonus are all required");
    }
    BigDecimal margin = scale(rule.marginPct());
    BigDecimal payment = scale(rule.paymentBonusPct());
    BigDecimal training = scale(rule.trainingBonusPct());
    if (margin.signum() < 0 || payment.signum() < 0 || training.signum() < 0) {
      throw new ValidationException("A percentage cannot be negative");
    }
    if (margin.compareTo(HUNDRED) > 0) {
      throw new ValidationException("Margin cannot be more than 100%");
    }
    if (payment.add(training).compareTo(HUNDRED) > 0) {
      throw new ValidationException("Payment and training bonus together cannot be more than 100%");
    }
    return new PoolRule(margin, payment, training);
  }

  public CommissionRule commission(CommissionRule rule) {
    if (rule == null || rule.marginCut() == null || rule.paymentCut() == null || rule.trainingCut() == null) {
      throw new ValidationException("Margin, payment and training cuts are all required");
    }
    return new CommissionRule(cut(rule.marginCut()), cut(rule.paymentCut()), cut(rule.trainingCut()));
  }

  /** Upper-cases plan codes, rejects blanks, duplicates and discounts outside 0-100. */
  public List<SellRight> sellRights(List<SellRight> rights) {
    if (rights == null) {
      throw new ValidationException("Selling rights are required");
    }
    List<SellRight> result = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (SellRight right : rights) {
      if (right == null || right.planCode() == null || right.planCode().isBlank() || right.maxDiscountPercent() == null) {
        throw new ValidationException("Each selling right needs a plan and a maximum discount");
      }
      String code = right.planCode().trim().toUpperCase(Locale.ROOT);
      BigDecimal max = scale(right.maxDiscountPercent());
      if (max.signum() < 0 || max.compareTo(HUNDRED) > 0) {
        throw new ValidationException("A discount must be between 0% and 100%");
      }
      if (!seen.add(code)) {
        throw new ValidationException("Plan " + code + " is listed twice");
      }
      result.add(new SellRight(code, max));
    }
    return result;
  }

  /** {@code proposed} must be inside the parent's effective rights, plan by plan. */
  public void withinParent(List<SellRight> proposed, List<SellRight> parentEffective) {
    Map<String, BigDecimal> parent = parentEffective.stream()
        .collect(Collectors.toMap(SellRight::planCode, SellRight::maxDiscountPercent, BigDecimal::min));
    for (SellRight right : proposed) {
      BigDecimal parentMax = parent.get(right.planCode());
      if (parentMax == null) {
        throw new ValidationException("Plan " + right.planCode() + " is not in your own selling rights");
      }
      if (right.maxDiscountPercent().compareTo(parentMax) > 0) {
        throw new ValidationException("Discount for " + right.planCode() + " cannot be more than "
            + scale(parentMax).toPlainString() + "%");
      }
    }
  }

  private static BigDecimal cut(BigDecimal value) {
    BigDecimal v = scale(value);
    if (v.signum() < 0 || v.compareTo(HUNDRED) > 0) {
      throw new ValidationException("A cut must be between 0% and 100%");
    }
    return v;
  }

  private static BigDecimal scale(BigDecimal value) {
    return value.setScale(2, RoundingMode.HALF_UP);
  }
}
