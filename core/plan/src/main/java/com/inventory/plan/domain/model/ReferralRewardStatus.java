package com.inventory.plan.domain.model;

/**
 * Reward lifecycle (§11): CREDITING → CREDITED as soon as the referee pays, or VOID / CLAWED_BACK.
 * PENDING and APPROVED belong to rewards recorded while rewards were held; new rewards never take them.
 */
public enum ReferralRewardStatus {
  /** Old rewards only: recorded inside the former hold period. */
  PENDING,
  /** Old rewards only: cleared for crediting under the former hold. */
  APPROVED,
  /** Recorded; the wallet credit is in progress, or failed and is retried on the next call for the order. */
  CREDITING,
  CREDITED,
  /** Never credited: refunded in time, cap reached, or rejected. */
  VOID,
  /** Credited, then taken back after a refund. */
  CLAWED_BACK
}
