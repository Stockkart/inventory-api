package com.inventory.user.api;

import java.math.BigDecimal;

/** Admin-set split of a sale's pool on a top-level broker: percentages, scale 2. */
public record PoolRule(BigDecimal marginPct, BigDecimal paymentBonusPct, BigDecimal trainingBonusPct) {}
