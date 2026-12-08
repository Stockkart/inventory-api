package com.inventory.plan.domain.model;

/** What a ledger row is: the sale itself, or a follow-up that points at a sale row (spec section 8.7). */
public enum BrokerRowKind { SALE, REVIEW_APPROVED, TRAINING_RELEASED, FORFEITED, REVERSED }
