package com.inventory.hr.domain.model.enums;

/** A worker's name/phone change request (team-app-fixes R10). Only PENDING is open. */
public enum ProfileChangeStatus {
  PENDING,
  APPROVED,
  REJECTED,
  /** The worker took it back, or sent their current details again. */
  WITHDRAWN
}
