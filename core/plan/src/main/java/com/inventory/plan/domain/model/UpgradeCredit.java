package com.inventory.plan.domain.model;

import java.math.BigDecimal;

/**
 * What the unused part of the shop's current paid plan is worth when it upgrades mid-term (owner
 * decision 2026-11-29): taken off the new plan's price at checkout. The new plan starts now.
 *
 * @param amount the unused value, in rupees, never negative
 * @param fromPlanCode the plan being upgraded from
 * @param fromPlanName its name, as shown on the checkout line
 * @param daysLeft whole days left on the current paid plan (rounded up)
 */
public record UpgradeCredit(BigDecimal amount, String fromPlanCode, String fromPlanName, long daysLeft) {}
