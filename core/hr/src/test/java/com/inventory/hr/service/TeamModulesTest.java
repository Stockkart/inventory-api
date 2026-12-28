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
  void everyPermissionGivesTheThreeTilesInTheirFixedOrder() {
    assertEquals(List.of("APPROVALS", "TEAM_TODAY", "EMPLOYEES"),
        TeamModules.of(EnumSet.allOf(HrPermission.class)));
  }

  @Test
  void theManagerDefaultRowGetsAllThree() {
    assertEquals(List.of("APPROVALS", "TEAM_TODAY", "EMPLOYEES"), TeamModules.of(EnumSet.of(
        HrPermission.VIEW_ATTENDANCE, HrPermission.MARK_ATTENDANCE, HrPermission.APPROVE_LEAVE,
        HrPermission.VIEW_EMPLOYEES, HrPermission.SELF_CHECK_IN, HrPermission.SEND_NOTICES)));
  }

  @Test
  void approvalsComesWithAnyOfTheThreeDecidingPermissions() {
    for (HrPermission p : List.of(HrPermission.APPROVE_LEAVE, HrPermission.MARK_ATTENDANCE,
        HrPermission.ADD_EDIT_EMPLOYEES)) {
      assertEquals(List.of("APPROVALS"), TeamModules.of(Set.of(p)), p.name());
    }
  }

  @Test
  void viewingAloneGivesOnlyItsTile() {
    assertEquals(List.of("TEAM_TODAY"), TeamModules.of(Set.of(HrPermission.VIEW_ATTENDANCE)));
    assertEquals(List.of("EMPLOYEES"), TeamModules.of(Set.of(HrPermission.VIEW_EMPLOYEES)));
  }

  @Test
  void selfCheckInAloneOrNothingGivesNoTile() {
    assertEquals(List.of(), TeamModules.of(Set.of(HrPermission.SELF_CHECK_IN)));
    assertEquals(List.of(), TeamModules.of(Set.of()));
    assertEquals(List.of(), TeamModules.of(null));
  }

  @Test
  void payrollAndSettingsPermissionsOpenNoPhaseOneTile() {
    assertEquals(List.of(), TeamModules.of(EnumSet.of(HrPermission.VIEW_SALARIES,
        HrPermission.MANAGE_SETTINGS, HrPermission.SEND_NOTICES)));
  }

  @Test
  void theListCannotBeChangedByACaller() {
    assertThrows(UnsupportedOperationException.class,
        () -> TeamModules.of(Set.of(HrPermission.VIEW_EMPLOYEES)).add("X"));
  }
}
