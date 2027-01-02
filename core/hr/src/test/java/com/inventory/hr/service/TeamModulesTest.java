package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.hr.domain.model.enums.HrPermission;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Team-app-manager R1.2. */
class TeamModulesTest {

  @Test
  void everyPermissionGivesEveryTileInTheFixedOrder() {
    assertEquals(List.of("SCAN_CARD", "APPROVALS", "TEAM_TODAY", "LEAVE_CALENDAR", "EMPLOYEES",
        "NOTICES_SEND", "PAYROLL", "ADVANCES"),
        TeamModules.of(EnumSet.allOf(HrPermission.class)));
  }

  @Test
  void theManagerDefaultRowGetsItsSixTiles() {
    assertEquals(List.of("SCAN_CARD", "APPROVALS", "TEAM_TODAY", "LEAVE_CALENDAR", "EMPLOYEES",
        "NOTICES_SEND"), TeamModules.of(EnumSet.of(
        HrPermission.VIEW_ATTENDANCE, HrPermission.MARK_ATTENDANCE, HrPermission.APPROVE_LEAVE,
        HrPermission.VIEW_EMPLOYEES, HrPermission.SELF_CHECK_IN, HrPermission.SEND_NOTICES)));
  }

  @Test
  void approvalsComesWithAnyOfTheThreeDecidingPermissions() {
    for (HrPermission p : List.of(HrPermission.APPROVE_LEAVE, HrPermission.ADD_EDIT_EMPLOYEES)) {
      assertEquals(List.of("APPROVALS"), TeamModules.of(Set.of(p)), p.name());
    }
    assertEquals(List.of("SCAN_CARD", "APPROVALS"),
        TeamModules.of(Set.of(HrPermission.MARK_ATTENDANCE)));
  }

  @Test
  void viewingAloneGivesOnlyItsTile() {
    assertEquals(List.of("TEAM_TODAY", "LEAVE_CALENDAR"),
        TeamModules.of(Set.of(HrPermission.VIEW_ATTENDANCE)));
    assertEquals(List.of("EMPLOYEES"), TeamModules.of(Set.of(HrPermission.VIEW_EMPLOYEES)));
  }

  @Test
  void selfCheckInAloneOrNothingGivesNoTile() {
    assertEquals(List.of(), TeamModules.of(Set.of(HrPermission.SELF_CHECK_IN)));
    assertEquals(List.of(), TeamModules.of(Set.of()));
    assertEquals(List.of(), TeamModules.of(null));
  }

  @Test
  void salariesAndSettingsOpenNoTile() {
    assertEquals(List.of(), TeamModules.of(EnumSet.of(HrPermission.VIEW_SALARIES,
        HrPermission.MANAGE_SETTINGS)));
  }

  @Test
  void phaseTwoTilesFollowTheirPermissions() {
    assertEquals(List.of("NOTICES_SEND"), TeamModules.of(Set.of(HrPermission.SEND_NOTICES)));
    assertEquals(List.of("PAYROLL"), TeamModules.of(Set.of(HrPermission.RUN_PAYROLL)));
    assertEquals(List.of("PAYROLL"), TeamModules.of(Set.of(HrPermission.RECORD_PAYMENTS)));
    assertEquals(List.of("ADVANCES"), TeamModules.of(Set.of(HrPermission.MANAGE_ADVANCES)));
  }

  @Test
  void theListCannotBeChangedByACaller() {
    assertThrows(UnsupportedOperationException.class,
        () -> TeamModules.of(Set.of(HrPermission.VIEW_EMPLOYEES)).add("X"));
  }
}
