package com.inventory.hr.domain.model.enums;

/** Who a notice is for (team-app-requests-notices R3.1, D2). */
public enum NoticeAudience {
  /** Every ACTIVE employee of the shop linked to a login, at the time of sending. */
  EVERYONE,
  /** The employees the sender chose. */
  CHOSEN
}
