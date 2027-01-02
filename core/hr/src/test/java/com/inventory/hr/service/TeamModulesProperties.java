package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.enums.HrPermission;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Team-app-manager R1.2: {@link TeamModules#of} over every set of HR permissions. */
class TeamModulesProperties {

  private static final List<String> ORDER = List.of(TeamModules.SCAN_CARD, TeamModules.APPROVALS,
      TeamModules.TEAM_TODAY, TeamModules.LEAVE_CALENDAR, TeamModules.EMPLOYEES,
      TeamModules.NOTICES_SEND, TeamModules.PAYROLL, TeamModules.ADVANCES);

  /** The permissions each tile needs; the tile appears iff the set holds one of them. */
  private static final Map<String, Set<HrPermission>> NEEDS = Map.of(
      TeamModules.SCAN_CARD, EnumSet.of(HrPermission.MARK_ATTENDANCE),
      TeamModules.APPROVALS, EnumSet.of(HrPermission.APPROVE_LEAVE, HrPermission.MARK_ATTENDANCE,
          HrPermission.ADD_EDIT_EMPLOYEES),
      TeamModules.TEAM_TODAY, EnumSet.of(HrPermission.VIEW_ATTENDANCE),
      TeamModules.LEAVE_CALENDAR, EnumSet.of(HrPermission.VIEW_ATTENDANCE),
      TeamModules.EMPLOYEES, EnumSet.of(HrPermission.VIEW_EMPLOYEES),
      TeamModules.NOTICES_SEND, EnumSet.of(HrPermission.SEND_NOTICES),
      TeamModules.PAYROLL, EnumSet.of(HrPermission.RUN_PAYROLL, HrPermission.RECORD_PAYMENTS),
      TeamModules.ADVANCES, EnumSet.of(HrPermission.MANAGE_ADVANCES));

  @Provide
  Arbitrary<Set<HrPermission>> permissionSets() {
    return Arbitraries.subsetOf(HrPermission.values());
  }

  @Property
  void aTileAppearsExactlyWhenOneOfItsPermissionsIsHeld(
      @ForAll("permissionSets") Set<HrPermission> permissions) {
    List<String> modules = TeamModules.of(permissions);
    for (String key : ORDER) {
      boolean allowed = NEEDS.get(key).stream().anyMatch(permissions::contains);
      assertEquals(allowed, modules.contains(key), key + " for " + permissions);
    }
  }

  @Property
  void theOrderIsFixedAndNoKeyRepeats(@ForAll("permissionSets") Set<HrPermission> permissions) {
    List<String> modules = TeamModules.of(permissions);
    assertEquals(ORDER.stream().filter(modules::contains).toList(), modules,
        "a sub-list of the fixed order for " + permissions);
  }

  @Property
  void selfCheckInNeverAddsATile(@ForAll("permissionSets") Set<HrPermission> permissions) {
    EnumSet<HrPermission> with = EnumSet.noneOf(HrPermission.class);
    with.addAll(permissions);
    with.add(HrPermission.SELF_CHECK_IN);
    EnumSet<HrPermission> without = EnumSet.copyOf(with);
    without.remove(HrPermission.SELF_CHECK_IN);
    assertEquals(TeamModules.of(without), TeamModules.of(with));
    assertTrue(TeamModules.of(EnumSet.of(HrPermission.SELF_CHECK_IN)).isEmpty());
  }
}
