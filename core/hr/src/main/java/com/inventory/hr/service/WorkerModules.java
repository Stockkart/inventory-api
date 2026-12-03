package com.inventory.hr.service;

import java.util.List;

/**
 * The modules the Stockkart Team app shows on Home, decided by the server per shop
 * (worker-app R6.4, D10, DD10). The app renders exactly this list, in this order, and shows an
 * unknown key as "Update the app to use this" (R6.6).
 *
 * <p>A constant for every shop in this version. A per-shop switch can replace the body of {@link
 * #forShop(String)} later without an app release.
 */
public final class WorkerModules {

  public static final String ATTENDANCE = "ATTENDANCE";
  public static final String HISTORY = "HISTORY";
  public static final String PROFILE = "PROFILE";
  /** Leave balances, asking for leave and its history (team-app-requests-notices R1). */
  public static final String LEAVE = "LEAVE";
  /** The shop's notices to the worker (team-app-requests-notices R3.3). */
  public static final String NOTICES = "NOTICES";
  /** Payslips, salary, advance and the month so far (team-app-pay A1). */
  public static final String PAY = "PAY";

  /**
   * The list every shop gets today; Attendance first because its tile is first and largest. An
   * app older than a key shows it as "Update the app to use this" (R6.6).
   */
  static final List<String> DEFAULT = List.of(ATTENDANCE, HISTORY, LEAVE, NOTICES, PAY, PROFILE);

  private WorkerModules() {}

  /**
   * The module keys for the worker Home of {@code shopId}, in display order, without duplicates.
   *
   * @param shopId the shop the worker is ACTIVE in; unused in this version but part of the contract
   */
  public static List<String> forShop(String shopId) {
    return DEFAULT;
  }
}
