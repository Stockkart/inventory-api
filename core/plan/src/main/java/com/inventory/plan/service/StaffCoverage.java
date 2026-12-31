package com.inventory.plan.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.DetailedException;
import com.inventory.plan.api.port.StaffCountPort;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

/** How many extra staff an HR shop must buy with a plan, and how many paid years a top-up covers. Read-only. */
@Service
public class StaffCoverage {

  @Autowired
  private StaffCountPort staffCount;

  @Autowired
  private EntitlementService entitlementService;

  @Autowired
  private PlanTransactionRepository planTransactionRepository;

  /**
   * Refuses a plan cart whose extra staff do not cover the shop. It must cover the staff counted now;
   * an early renewal must also keep the allowance the shop has, because the new term's staff replace
   * the running ones. A plan without a staff limit needs no cover.
   *
   * @throws DetailedException {@code STAFF_NOT_COVERED} (409)
   */
  public void requireCovered(String shopId, Plan plan, int extraStaff, boolean earlyRenewal) {
    if (plan.getStaffLimit() == null || plan.isUnlimited()) {
      return;
    }
    int counted = staffCount.countedStaff(shopId);
    int needed = counted;
    if (earlyRenewal) {
      Integer allowance = entitlementService.compute(shopId, Instant.now()).staffLimit();
      needed = allowance == null ? counted : Math.max(counted, allowance);
    }
    int extraNeeded = Math.max(0, needed - plan.getStaffLimit());
    if (extraStaff >= extraNeeded) {
      return;
    }
    String message = needed > counted
        ? "Your plan covers " + needed + " staff now. Add " + extraNeeded
            + " extra staff to renew early, or renew after it ends to pay for fewer."
        : "You have " + counted + " staff. Add " + extraNeeded + " extra staff, or mark some as left.";
    throw new DetailedException(ErrorCode.STAFF_NOT_COVERED, message, Map.of(
        "counted", counted, "needed", needed, "included", plan.getStaffLimit(), "extraNeeded", extraNeeded));
  }

  /** Paid terms of the plan that have not ended, at least one: months an admin granted are not charged. */
  public int paidYearsLeft(String shopId, Plan plan, Instant now) {
    return Math.max(1, livePaidEnds(shopId, plan.getCode(), now).size());
  }

  /** End of the last paid term a top-up covers; the plan's end while only granted months are left. */
  Instant paidUntil(String shopId, String planCode, Instant planEnd, Instant now) {
    return livePaidEnds(shopId, planCode, now).stream()
        .filter(end -> !end.isAfter(planEnd))
        .max(Comparator.naturalOrder())
        .orElse(planEnd);
  }

  /**
   * Every term of the plan an order paid for, refunded ones included. Terms bought before the shop's
   * latest unrefunded term on another plan are left out: moving to that plan used them up.
   */
  List<PlanTransaction> paidTerms(String shopId, String planCode) {
    List<PlanTransaction> all = planTransactionRepository.findByShopId(shopId, Sort.by("createdAt"));
    Instant leftAt = latestOnAnotherPlan(all, planCode).orElse(null);
    return all.stream()
        .filter(term -> term.getPaymentOrderId() != null && term.getTermEndsAt() != null
            && planCode.equals(term.getPlanCode()))
        .filter(term -> leftAt == null || (term.getCreatedAt() != null && term.getCreatedAt().isAfter(leftAt)))
        .toList();
  }

  /**
   * When the shop last bought an upgrade that credited this plan's unused time and staff, and was not
   * refunded; empty when none did. Leaving the plan by a refund credits nothing.
   *
   * <p>shortcut: assumes the credited plan is this one, store the credited plan code on the term if a
   * third HR plan is added
   */
  Optional<Instant> upgradeLastCreditedAt(String shopId, String planCode) {
    return latestOnAnotherPlan(planTransactionRepository.findByShopId(shopId, Sort.by("createdAt")).stream()
        .filter(term -> term.getUpgradeCredit() != null).toList(), planCode);
  }

  /** When the latest unrefunded term on a plan other than {@code planCode} was bought or granted. */
  private static Optional<Instant> latestOnAnotherPlan(List<PlanTransaction> terms, String planCode) {
    return terms.stream()
        .filter(term -> term.getRefundedAt() == null && term.getCreatedAt() != null
            && !planCode.equals(term.getPlanCode()))
        .map(PlanTransaction::getCreatedAt)
        .max(Comparator.naturalOrder());
  }

  private List<Instant> livePaidEnds(String shopId, String planCode, Instant now) {
    return paidTerms(shopId, planCode).stream()
        .filter(term -> term.getRefundedAt() == null && term.getTermEndsAt().isAfter(now))
        .map(PlanTransaction::getTermEndsAt)
        .toList();
  }
}
