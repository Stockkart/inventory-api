package com.inventory.user.api;

import java.math.BigDecimal;

/** One plan a broker may sell and the most discount it may give, as a percent of the plan's list price. */
public record SellRight(String planCode, BigDecimal maxDiscountPercent) {}
