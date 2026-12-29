package com.inventory.hr.service;

import org.springframework.util.StringUtils;

/**
 * The only place that words a worker-app notification (worker-app R4.13, R10.3). Every builder
 * takes names, the shop name and the rejection reason, and nothing else, so a text can never carry
 * a phone number, an e-mail address, pay or a document: the caller has no parameter to put them
 * in. {@code JOIN_REQUEST_RECEIVED} rows name the worker only; the worker-facing rows name the shop.
 */
public final class WorkerNotificationTexts {

  private WorkerNotificationTexts() {}

  /** To the approvers: a join request was filed. */
  public static String joinRequestReceived(String workerName) {
    return workerName + " asked to join";
  }

  /** To the worker: {@code JOIN_REQUEST_APPROVED}, whether the approval created or linked (R10.2). */
  public static String joinRequestApproved(String shopName) {
    return shopName + " accepted you";
  }

  /** To the worker: {@code JOIN_REQUEST_REJECTED}; the reason (already trimmed) when given. */
  public static String joinRequestRejected(String shopName, String reason) {
    return withReason(shopName + " did not accept your request", reason);
  }

  /** To the worker: {@code PROFILE_REQUESTED} (worker-app R8.7). */
  public static String profileRequested(String shopName) {
    return shopName + " asked for your profile details";
  }

  /** To the approvers: {@code PROFILE_CHANGE_REQUESTED} (team-app-fixes R10.3); the name only. */
  public static String profileChangeRequested(String workerName) {
    return workerName + " asked to change their name or phone";
  }

  /** To the worker: {@code PROFILE_CHANGE_APPROVED}. */
  public static String profileChangeApproved(String shopName) {
    return shopName + " approved your profile change";
  }

  /** To the worker: {@code PROFILE_CHANGE_REJECTED}; the note (already trimmed) when given. */
  public static String profileChangeRejected(String shopName, String note) {
    return withReason(shopName + " did not approve your profile change", note);
  }

  /** To the worker: {@code DEVICE_REPLACED} (team-app-fixes R7.3); no phone details. */
  public static String deviceReplaced() {
    return "Your attendance moved to a new phone. The old phone can no longer punch.";
  }

  /**
   * To the people who mark attendance: {@code PRESENCE_AWAY} (away-alerts L4.3), e.g. "Ravi Kumar
   * left the shop area at 14:05". {@code time} is HH:mm, Asia/Kolkata. No distance, no place.
   */
  public static String presenceAway(String employeeName, String time) {
    return employeeName + " left the shop area at " + time;
  }

  /** To the worker: {@code PRESENCE_AWAY_SELF} (away-alerts L4.3). */
  public static String presenceAwaySelf(String time) {
    return "You left the shop area at " + time + ". Check out if you are leaving.";
  }

  private static String withReason(String sentence, String reason) {
    return StringUtils.hasText(reason) ? sentence + ": " + reason.trim() : sentence;
  }
}
