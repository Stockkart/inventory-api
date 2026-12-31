package com.inventory.plan.domain.model;

import java.math.BigDecimal;

/**
 * An extra-staff add-on a refund ended early.
 *
 * @param sourceOrderId the order that bought it; null for an admin grant
 * @param amountOwed what was paid for the years it no longer runs; zero when nothing is owed
 */
public record EndedStaff(String addOnId, String sourceOrderId, BigDecimal amountOwed) {}
