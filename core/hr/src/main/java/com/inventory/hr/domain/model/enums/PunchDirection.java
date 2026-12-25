package com.inventory.hr.domain.model.enums;

/**
 * Check-in or check-out, by order (team-app-fixes R13.1): the 1st, 3rd, … counted punch of the
 * day is IN, the 2nd, 4th, … is OUT. Punches stored before this rule may say OUT for a later
 * check-in; the day is always worked out from the order, never from the stored value.
 */
public enum PunchDirection {
  IN,
  OUT
}
