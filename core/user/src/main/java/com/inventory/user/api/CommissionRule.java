package com.inventory.user.api;

import java.math.BigDecimal;

/** What a parent takes from its child's earnings, per pool part: percentages, scale 2. */
public record CommissionRule(BigDecimal marginCut, BigDecimal paymentCut, BigDecimal trainingCut) {}
