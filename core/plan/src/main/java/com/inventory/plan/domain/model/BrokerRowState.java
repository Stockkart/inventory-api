package com.inventory.plan.domain.model;

/** The state a SALE row is written in. Later changes are follow-up rows, never edits. */
public enum BrokerRowState { AVAILABLE, HELD_TRAINING, HELD_REVIEW }
