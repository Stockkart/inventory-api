package com.inventory.common.constants;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Enum containing all error codes and their corresponding HTTP status codes and messages.
 */
@Getter
public enum ErrorCode {
  // Common errors (1000-1999)
  INTERNAL_SERVER_ERROR(1000, "Internal server error", HttpStatus.INTERNAL_SERVER_ERROR),
  INVALID_INPUT(1001, "Invalid input provided", HttpStatus.BAD_REQUEST),
  RESOURCE_NOT_FOUND(1002, "The requested resource was not found", HttpStatus.NOT_FOUND),
  ACCESS_DENIED(1003, "Access denied", HttpStatus.FORBIDDEN),
  UNAUTHORIZED(1004, "Authentication required", HttpStatus.UNAUTHORIZED),
  METHOD_NOT_ALLOWED(1005, "Method not allowed", HttpStatus.METHOD_NOT_ALLOWED),
  VALIDATION_ERROR(1006, "Validation error", HttpStatus.BAD_REQUEST),
  DUPLICATE_RESOURCE(1007, "Resource already exists", HttpStatus.CONFLICT),
  /** Overloaded for a moment (e.g. no free database connection within mongo.pool.max-wait-ms). */
  SERVICE_BUSY(1008, "The server is busy, please try again in a moment", HttpStatus.SERVICE_UNAVAILABLE),
  TOO_MANY_REQUESTS(1009, "Too many requests, try again shortly", HttpStatus.TOO_MANY_REQUESTS),

  // Business errors (2000-2999)
  BUSINESS_VALIDATION_ERROR(2000, "Business validation error", HttpStatus.BAD_REQUEST),

  // Product related errors (3000-3999)
  PRODUCT_NOT_FOUND(3000, "Product not found", HttpStatus.NOT_FOUND),
  INSUFFICIENT_STOCK(3001, "Insufficient stock available", HttpStatus.BAD_REQUEST),
  RATE_RULE_INVALID(3002, "Invalid rate rule", HttpStatus.BAD_REQUEST),
  RATE_RULE_BASE_NOT_ALLOWED(3003, "Rate rule base not allowed for this shop type", HttpStatus.BAD_REQUEST),
  RATE_RULES_CONFLICT(3004, "Rate rules were changed at the same time", HttpStatus.CONFLICT),
  BILL_NOT_OPEN(3005, "The bill is no longer open", HttpStatus.CONFLICT),

  // User related errors (4000-4999)
  USER_NOT_FOUND(4000, "User not found", HttpStatus.NOT_FOUND),
  INVALID_CREDENTIALS(4001, "Invalid credentials", HttpStatus.UNAUTHORIZED),
  USER_ALREADY_EXISTS(4002, "User already exists", HttpStatus.CONFLICT),
  ACCOUNT_DISABLED(4003, "Account is disabled", HttpStatus.UNAUTHORIZED), // 401 Unauthorized is more appropriate than 403 Forbidden for login attempts
  /**
   * {@code POST /auth/login} with a Google ID token whose e-mail has no account (worker-app DD20).
   * The text is what the web has always shown; the Stockkart Team app matches it to open the phone
   * step with the same token instead of showing it. A wrong password or a token for another client
   * stays {@link #INVALID_CREDENTIALS}.
   */
  OAUTH_ACCOUNT_NOT_FOUND(4004, "No account found for this Google account. Please sign up first.",
      HttpStatus.UNAUTHORIZED),
  PASSWORD_CHANGE_REQUIRED(4005, "Set a new password to continue", HttpStatus.FORBIDDEN),
  SIGNUP_OTP_INVALID(4006, "Invalid OTP", HttpStatus.BAD_REQUEST),
  SIGNUP_OTP_EXPIRED(4007, "OTP expired, request a new one", HttpStatus.BAD_REQUEST),
  SIGNUP_OTP_RESEND_TOO_SOON(4008, "Wait a minute before asking for a new code", HttpStatus.TOO_MANY_REQUESTS),
  SIGNUP_OTP_LIMIT(4009, "Too many codes for this email today", HttpStatus.TOO_MANY_REQUESTS),
  SIGNUP_BUSY(4010, "Sign-up is busy, try again later", HttpStatus.SERVICE_UNAVAILABLE),
  /**
   * A Stockkart Team app session ended because the same account signed in to the app on another
   * phone (team-app-fixes R7). Always 401; the body carries {@code code} and {@code
   * details.reason} so the app can say why ({@code SessionEndedException}).
   */
  SIGNED_IN_ELSEWHERE(4011, "You signed in on another phone.", HttpStatus.UNAUTHORIZED),

  // Order related errors (5000-5999)
  ORDER_NOT_FOUND(5000, "Order not found", HttpStatus.NOT_FOUND),
  INVALID_ORDER_STATUS(5001, "Invalid order status", HttpStatus.BAD_REQUEST),
  IDEMPOTENCY_KEY_REUSED(5002, "Idempotency key was already used for a different request", HttpStatus.CONFLICT),
  /** The order was paid (or is being fulfilled), so it can no longer be cancelled. */
  ORDER_NOT_CANCELLABLE(5003, "This order can no longer be cancelled", HttpStatus.CONFLICT),
  /** The order's payment has not gone through, so it has no receipt. */
  RECEIPT_NOT_AVAILABLE(5004, "A receipt is available once the payment has gone through", HttpStatus.CONFLICT),

  // Plan / subscription errors (6000-6999)
  PLAN_EXPIRED(6000, "Plan or trial has expired", HttpStatus.PAYMENT_REQUIRED),
  FEATURE_NOT_IN_PLAN(6001, "Feature is not included in the current plan", HttpStatus.PAYMENT_REQUIRED),
  SEAT_LIMIT_REACHED(6002, "User seat limit reached for the current plan", HttpStatus.PAYMENT_REQUIRED),
  OCR_QUOTA_EXCEEDED(6003, "OCR quota exhausted for the current period", HttpStatus.PAYMENT_REQUIRED),
  VOUCHER_REJECTED(6010, "Voucher cannot be applied", HttpStatus.BAD_REQUEST),
  WALLET_BALANCE_CHANGED(6011, "Wallet balance changed; refresh the quote", HttpStatus.CONFLICT),
  ORDER_NOT_REFUNDABLE(6012, "This order cannot be refunded in its current state", HttpStatus.CONFLICT),
  /** A lower plan was chosen while the current paid plan still has days left. */
  PLAN_CHANGE_NOT_ALLOWED(6020, "Your current plan is still active; you can renew or upgrade it now, or move to a lower plan after it ends",
      HttpStatus.CONFLICT),
  /** The cart buys an HR plan with too few extra staff; the details say how many are needed. */
  STAFF_NOT_COVERED(6021, "This plan does not cover all your staff. Add extra staff.", HttpStatus.CONFLICT),

  // Taxation / GST errors (7000-7999)
  GST_CONFIGURATION_MISSING(7000, "GST configuration is incomplete",
      HttpStatus.UNPROCESSABLE_ENTITY),

  // HR errors (8000-8099). Messages are plain sentences and never carry amounts, account
  // numbers or UPI ids, because GlobalExceptionHandler logs them.
  HR_NOT_LINKED(8000, "Your login is not linked to an employee in this shop",
      HttpStatus.NOT_FOUND),
  HR_EMPLOYEE_CODE_TAKEN(8001, "This employee code is already used in this shop",
      HttpStatus.CONFLICT),
  HR_LOGIN_ALREADY_LINKED(8002, "This login is already linked to another employee",
      HttpStatus.CONFLICT),
  HR_PERIOD_LOCKED(8003, "Payroll for this month is finalised, so it cannot be changed",
      HttpStatus.CONFLICT),
  HR_UNMARKED_DAYS(8004, "Some employees have unmarked days in this month",
      HttpStatus.UNPROCESSABLE_ENTITY),
  HR_RUN_STATE_CONFLICT(8005, "This payroll run cannot do that in its current state",
      HttpStatus.CONFLICT),
  HR_RUN_HAS_PAYMENTS(8006, "Undo the salary payments of this run first", HttpStatus.CONFLICT),
  HR_LEAVE_OVERLAP(8007, "This leave overlaps another leave request", HttpStatus.CONFLICT),
  HR_LEAVE_BALANCE_EXCEEDED(8008, "Not enough leave balance for this leave type",
      HttpStatus.UNPROCESSABLE_ENTITY),
  HR_LEAVE_STATE_CONFLICT(8009, "This leave request has already been decided",
      HttpStatus.CONFLICT),
  HR_ADVANCE_HAS_RECOVERIES(8010, "Part of this advance has already been recovered",
      HttpStatus.CONFLICT),
  HR_EMPLOYEE_NOT_EMPLOYED(8011, "The employee was not employed on this date",
      HttpStatus.UNPROCESSABLE_ENTITY),
  HR_NO_EMAIL(8012, "This employee has no email address", HttpStatus.UNPROCESSABLE_ENTITY),
  HR_CONCURRENT_UPDATE(8013, "Someone else changed this record. Reload and try again",
      HttpStatus.CONFLICT),
  HR_DAY_HAS_LEAVE(8014, "Change or cancel the leave first", HttpStatus.CONFLICT),
  HR_RUN_ORDER(8015, "Payroll months must be finalised oldest first and reopened newest first",
      HttpStatus.CONFLICT),
  HR_QUERY_TOO_SLOW(8016,
      "This HR screen took too long to load. Please try again in a minute.",
      HttpStatus.SERVICE_UNAVAILABLE),
  /** A system account code (1250/2400/5700) is taken by the shop's own account. */
  HR_ACCOUNT_CONFLICT(8017,
      "An account in your chart of accounts uses a code payroll needs",
      HttpStatus.CONFLICT),
  /** Same 400 the cap returned before it had its own code. */
  HR_ACTIVE_EMPLOYEE_LIMIT(8018, "A shop can have at most 1,000 active employees",
      HttpStatus.BAD_REQUEST),
  /** Self check-in is switched off in HR settings. */
  HR_SELF_CHECKIN_OFF(8019, "Check-in from the browser is turned off. Use the Stockkart Team app", HttpStatus.CONFLICT),
  /** Location check, BLOCK: farther than the shop radius, or no location given. */
  HR_OUTSIDE_SHOP(8020, "You're not at the shop", HttpStatus.UNPROCESSABLE_ENTITY),
  /** Location check, BLOCK: the phone reported an accuracy worse than 200 m (or none). */
  HR_LOCATION_UNCLEAR(8021, "Location is not clear, please try again near a window",
      HttpStatus.UNPROCESSABLE_ENTITY),

  // Attendance app (biometric) 8022–8034. The app shows these word for word; the ones a worker
  // cannot fix themselves end with "Ask your manager to mark your attendance." (R7.10).
  /** Biometric app check-in is switched off in HR settings (R1.4). */
  HR_APP_OFF(8022,
      "Your shop has not turned on the Attendance app. Ask your manager to mark your attendance.",
      HttpStatus.CONFLICT),
  /** The pairing is unpaired, replaced or unknown; the app wipes itself on this (R3.2). */
  HR_APP_NOT_PAIRED(8023, "This phone is no longer paired. Ask your manager.",
      HttpStatus.FORBIDDEN),
  /** Signature, envelope or replay-with-changes failure; counted as a security signal (R5.8). */
  HR_APP_NOT_VERIFIED(8024,
      "This phone could not be verified. Ask your manager to re-pair it. "
          + "Ask your manager to mark your attendance.",
      HttpStatus.UNPROCESSABLE_ENTITY),
  /** Offline punch whose phone time is more than 24 h before it arrived (R6.11). */
  HR_APP_TOO_LATE(8025,
      "Too late to send this check-in. Ask your manager to mark your attendance.",
      HttpStatus.UNPROCESSABLE_ENTITY),
  /** Offline punch whose phone time is more than 5 min ahead of the server (R6.12). */
  HR_APP_CLOCK_WRONG(8026,
      "Your phone's clock is wrong. Fix the time, then ask your manager to mark your attendance.",
      HttpStatus.UNPROCESSABLE_ENTITY),
  /** Location check, BLOCK: the phone reported a mock (faked) location (R4.6). */
  HR_FAKE_LOCATION(8027, "Fake location detected", HttpStatus.UNPROCESSABLE_ENTITY),
  /** Over 20 punches per pairing per minute, or over 10 attempts on one code (R9.9, R9.10). */
  HR_TOO_MANY_ATTEMPTS(8028, "Too many attempts, wait a minute", HttpStatus.TOO_MANY_REQUESTS),
  /** Pairing code older than 15 minutes (R2.14). */
  HR_PAIRING_CODE_EXPIRED(8029, "This code has expired. Ask your manager for a new one.",
      HttpStatus.GONE),
  /** Pairing code already completed a pairing (R2.5, R2.14). */
  HR_PAIRING_CODE_USED(8030, "This code has already been used.", HttpStatus.CONFLICT),
  /** Pairing code cancelled by a newer code, "No" or "Don't agree" (R2.4, R2.14). */
  HR_PAIRING_CODE_CANCELLED(8031, "This code was cancelled. Ask your manager for a new one.",
      HttpStatus.CONFLICT),
  /** No code matches the 8 characters (R2.14). */
  HR_PAIRING_CODE_WRONG(8032, "This code is not right. Check the 8 characters and try again.",
      HttpStatus.NOT_FOUND),
  /** The employee of the code is EXITED (R2.14). */
  HR_PAIRING_EMPLOYEE_EXITED(8033,
      "This employee has left the shop, so the phone cannot be paired.",
      HttpStatus.UNPROCESSABLE_ENTITY),
  /** 5 refused codes from one installation in 15 minutes; %d = minutes to wait (R2.5). */
  HR_PAIRING_CODE_LOCKED(8034, "Too many wrong codes. Wait %d minutes and try again.",
      HttpStatus.TOO_MANY_REQUESTS),

  // Stockkart Team (worker-app) 8035–8047. Shown word for word in the app or the inbox.
  // 8042, 8043 and 8046 are unused: they belonged to the removed legacy pairing flows (D11); the
  // gaps are kept so the other codes do not move.
  /** A join request from an account that already has a shop or a linked ACTIVE employee (R3.7). */
  HR_WORKER_HAS_SHOP(8035, "You are already part of a shop. Leave it first.", HttpStatus.CONFLICT),
  /** A second join request while one is still Pending (R3.5). */
  HR_WORKER_REQUEST_PENDING(8036, "You already have a request waiting.", HttpStatus.CONFLICT),
  /** An approval that would give the account a second shop (R5.1). */
  HR_WORKER_LOGIN_IN_OTHER_SHOP(8037, "This login is already part of another shop.",
      HttpStatus.CONFLICT),
  /** Approve or reject on a request that is no longer Pending (R4.10). */
  HR_REQUEST_ALREADY_HANDLED(8038, "This request was already handled", HttpStatus.CONFLICT),
  /** "Link to existing" on an employee linked to another login; %s = employee code (R4.5). */
  HR_MATCH_LINKED_ELSEWHERE(8039, "%s is already linked to another login", HttpStatus.CONFLICT),
  /** "Link to existing" on an EXITED employee; %s = employee code (R4.5). */
  HR_MATCH_EXITED(8040, "%s has exited. Create a new employee instead.",
      HttpStatus.UNPROCESSABLE_ENTITY),
  /** A signed-in worker redeemed a code issued for another employee (R7.3, R7.4). */
  HR_PAIRING_WRONG_EMPLOYEE(8041, "This code is for a different employee. Ask your manager.",
      HttpStatus.FORBIDDEN),
  /** A request carried both a Bearer token and a device-key envelope (R9.1). */
  HR_TWO_CREDENTIALS(8044, "A request may carry a login or a phone signature, not both.",
      HttpStatus.BAD_REQUEST),
  /** A worker call that needs an active shop from an account that has none. */
  HR_WORKER_NOT_ACTIVE(8045, "You are not part of a shop.", HttpStatus.CONFLICT),
  /** A staff account with no linked employee used a worker-only call (R5.6). */
  HR_WORKER_ONLY(8047,
      "This app is for workers. Ask your manager to link your login to your employee record from "
          + "the Employees page.",
      HttpStatus.FORBIDDEN),
  /** Approving an attendance request for a day someone already marked by hand (phase 2). */
  HR_DAY_MARKED_BY_HAND(8048,
      "This day was already marked by hand. Change it on the attendance register instead",
      HttpStatus.CONFLICT),
  /**
   * The pay cycle has ended and is in the payroll review (payroll-cycle P2.1): only someone who
   * runs payroll may still change its attendance and leave.
   */
  HR_PERIOD_CLOSED(8049,
      "Attendance for this month is closed for the payroll review. Ask the person who runs payroll.",
      HttpStatus.CONFLICT),
  /**
   * A leave request would make a run of more working days of one leave type than the type allows
   * (team-app-fixes R9). Thrown as a {@code DetailedException}; the message names the type and
   * the limit, e.g. "Casual leave: at most 3 days in a row".
   */
  HR_LEAVE_MAX_CONSECUTIVE(8050, "This leave is longer than this leave type allows in a row",
      HttpStatus.UNPROCESSABLE_ENTITY),
  /**
   * Location check on and an Attendance app punch came with no location (away-alerts L1.1): always
   * refused, under Block and under Allow-and-flag. The app shows it word for word.
   */
  HR_LOCATION_OFF(8051, "Turn on location on your phone to check in",
      HttpStatus.UNPROCESSABLE_ENTITY),
  /**
   * A shift that someone is on today or from a later date cannot be removed (employee-shifts
   * S1.3, D6). The message names the shift and the number of people.
   */
  HR_SHIFT_IN_USE(8052, "People are on this shift. Move them first.", HttpStatus.CONFLICT),
  /** An HR shop's plan is full; the details carry {@code staffLimit} and {@code staffCount}. */
  HR_STAFF_LIMIT_REACHED(8053, "Your plan covers %d staff. Add extra staff to add more people.",
      HttpStatus.PAYMENT_REQUIRED),
  /** A staff QR card that was replaced, is not ours, or belongs to another shop: one answer. */
  HR_CARD_NOT_VALID(8054, "This card does not work. Print a new card for this person.",
      HttpStatus.NOT_FOUND),
  /** A guest's table session (group) has ended; the phone drops its secret and starts again. */
  CAFE_GROUP_CLOSED(9000, "This table session has ended. Scan the table's QR code again.",
      HttpStatus.GONE),
  /** QR ordering is off, not on the shop's plan, or the table is disabled. Same answer for all. */
  CAFE_ORDERING_UNAVAILABLE(9001, "Ordering from this table is not available right now.",
      HttpStatus.NOT_FOUND),
  /** A cashier edit lost a race with another write to the same QR order. */
  CAFE_ORDER_CHANGED(9002, "This order changed while you were editing it. Reload and try again.",
      HttpStatus.CONFLICT),
  /** One customer per table is on, and another customer holds this one. */
  CAFE_TABLE_TAKEN(9003, "This table is already taken. Please ask the staff.",
      HttpStatus.CONFLICT);

  /**
   * Message for {@link #HR_TOO_MANY_ATTEMPTS} on the worker paths (shop lookup, join request,
   * sign-up; worker-app R3.8, R14.1). The punch and pairing paths keep the enum's own "wait a
   * minute" text. Pass it as the exception message: {@code new BaseException(HR_TOO_MANY_ATTEMPTS,
   * HR_TOO_MANY_ATTEMPTS_WORKER_MESSAGE)}.
   */
  public static final String HR_TOO_MANY_ATTEMPTS_WORKER_MESSAGE =
      "Too many attempts, try again later";

  private final int code;
  private final String message;
  private final HttpStatus httpStatus;

  ErrorCode(int code, String message, HttpStatus httpStatus) {
    this.code = code;
    this.message = message;
    this.httpStatus = httpStatus;
  }
}
