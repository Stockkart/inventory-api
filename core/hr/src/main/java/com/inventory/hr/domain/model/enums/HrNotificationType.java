package com.inventory.hr.domain.model.enums;

/** In-app HR notification type (R6.9; worker-app R10.2). */
public enum HrNotificationType {
  LEAVE_REQUESTED,
  LEAVE_APPROVED,
  LEAVE_REJECTED,
  /** To the shop's approvers: a worker asked to join (text: worker's name only). */
  JOIN_REQUEST_RECEIVED,
  /** To the worker: a join request was approved, created or linked (text: shop name; R10.2). */
  JOIN_REQUEST_APPROVED,
  /** To the worker: a join request was rejected (text: shop name and the reason, if any). */
  JOIN_REQUEST_REJECTED,
  /** To the worker: the shop asked for their profile details (worker-app R8.7). */
  PROFILE_REQUESTED,
  /** To the shop's MARK_ATTENDANCE holders: a worker asked to mark attendance (phase 2). */
  ATTENDANCE_REQUESTED,
  /** To the worker: their attendance request was approved. */
  ATTENDANCE_REQUEST_APPROVED,
  /** To the worker: their attendance request was rejected (text: the day and the note). */
  ATTENDANCE_REQUEST_REJECTED,
  /** To each recipient: a notice from the shop (text: its title; phase 3). */
  NOTICE
}
