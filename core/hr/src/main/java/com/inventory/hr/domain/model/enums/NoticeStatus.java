package com.inventory.hr.domain.model.enums;

/** Whether a notice is still shown in the Stockkart Team app (R3.2). */
public enum NoticeStatus {
  ACTIVE,
  /** Withdrawn by the sender or another holder of SEND_NOTICES: gone from the app. */
  WITHDRAWN
}
