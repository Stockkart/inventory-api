package com.inventory.hr.domain.model.enums;

/**
 * How a leave type's yearly quota is given to someone who joins during the leave year (hr-
 * improvements R3). Every result is rounded down to a half day. A type stored before the rule
 * existed has none and is read as {@link #DAILY}, the original rule.
 */
public enum LeaveJoinRule {
  /** The whole yearly quota, whatever the join date. */
  FULL,
  /** Quota × months left in the leave year ÷ 12; the join month counts. */
  MONTHLY,
  /** Quota × quarters left in the leave year ÷ 4; the join quarter counts. */
  QUARTERLY,
  /** Quota × days left in the leave year ÷ days in the year (both ends counted). */
  DAILY
}
