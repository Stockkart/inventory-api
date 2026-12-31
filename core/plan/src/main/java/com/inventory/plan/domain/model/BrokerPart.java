package com.inventory.plan.domain.model;

/**
 * What a ledger row pays for: one of the three parts of a sale's pool (spec section 2.1), or VOUCHER_CUT,
 * the whole cut an HR plan voucher gives its named broker.
 */
public enum BrokerPart { MARGIN, PAYMENT, TRAINING, VOUCHER_CUT }
