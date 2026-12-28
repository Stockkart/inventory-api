package com.inventory.hr.service;

import com.inventory.hr.domain.model.enums.HrPermission;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * The Team tiles the Stockkart Team app shows an owner or manager, decided by the server from the
 * person's effective HR permissions (team-app-manager R1.2). Like {@link WorkerModules}, the app
 * draws exactly this list in this order and shows a key it does not know as "Update the app"
 * (R1.6), so a later phase can add keys without breaking older apps.
 *
 * <p>Each tile appears only with the permission its screens need on the web routes, so the app
 * never offers a screen the server would refuse.
 */
public final class TeamModules {

  /** One inbox of leave, leave-cancel, attendance, profile and join requests (R2). */
  public static final String APPROVALS = "APPROVALS";
  /** Today's register for the shop; marking lives inside it (R3, R4). */
  public static final String TEAM_TODAY = "TEAM_TODAY";
  /** The employee list with phone pairing (R5). */
  public static final String EMPLOYEES = "EMPLOYEES";

  private TeamModules() {}

  /**
   * The Team module keys for {@code permissions}, in display order, without duplicates; empty when
   * none applies (for example SELF_CHECK_IN alone).
   */
  public static List<String> of(Set<HrPermission> permissions) {
    if (permissions == null || permissions.isEmpty()) {
      return List.of();
    }
    List<String> keys = new ArrayList<>(3);
    if (permissions.contains(HrPermission.APPROVE_LEAVE)
        || permissions.contains(HrPermission.MARK_ATTENDANCE)
        || permissions.contains(HrPermission.ADD_EDIT_EMPLOYEES)) {
      keys.add(APPROVALS);
    }
    if (permissions.contains(HrPermission.VIEW_ATTENDANCE)) {
      keys.add(TEAM_TODAY);
    }
    if (permissions.contains(HrPermission.VIEW_EMPLOYEES)) {
      keys.add(EMPLOYEES);
    }
    return Collections.unmodifiableList(keys);
  }
}
