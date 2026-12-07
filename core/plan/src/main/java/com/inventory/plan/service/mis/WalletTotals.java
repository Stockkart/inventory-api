package com.inventory.plan.service.mis;

import java.math.BigDecimal;

/** Current totals across all wallets: liability (available + reserved) and unrecovered clawback. */
public record WalletTotals(BigDecimal liability, BigDecimal clawback) {}
