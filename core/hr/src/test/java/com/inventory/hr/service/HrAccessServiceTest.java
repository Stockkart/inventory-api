package com.inventory.hr.service;

import static com.inventory.hr.HrTestFixtures.SHOP;
import static com.inventory.hr.HrTestFixtures.USER;
import static com.inventory.hr.HrTestFixtures.access;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.hr.domain.model.HrRolePermissions;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.HrRolePermissionsRepository;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.rest.dto.response.ShopAccessResponse;
import com.inventory.user.service.RbacService;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@ExtendWith(MockitoExtension.class)
class HrAccessServiceTest {

  @Mock private RbacService rbacService;
  @Mock private HrRolePermissionsRepository rolePermissionsRepository;
  @Mock private EmployeeRepository employeeRepository;
  @InjectMocks private HrAccessService service;

  @AfterEach
  void clearRequest() {
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void theOwnerHasEveryPermissionWithoutAGridRead() {
    assertEquals(EnumSet.allOf(HrPermission.class),
        service.permissionsFor(access(true, "OWNER", true), USER, SHOP));
    verifyNoInteractions(rolePermissionsRepository);
  }

  @Test
  void aSwitchedOffMemberHasNoneWithoutAGridRead() {
    assertTrue(service.permissionsFor(access(false, "ADMIN", false), USER, SHOP).isEmpty());
    verifyNoInteractions(rolePermissionsRepository);
  }

  @Test
  void aStoredRowWinsOverTheDefault() {
    HrRolePermissions grid = new HrRolePermissions();
    grid.setRoles(Map.of(UserRole.CASHIER, List.of(HrPermission.MARK_ATTENDANCE)));
    when(rolePermissionsRepository.findByShopId(SHOP)).thenReturn(Optional.of(grid));

    // stored rows are closed again on read: MARK_ATTENDANCE brings VIEW_ATTENDANCE; the grid was
    // saved before SELF_CHECK_IN existed (no knownPermissions), so that one takes the default
    assertEquals(EnumSet.of(HrPermission.MARK_ATTENDANCE, HrPermission.VIEW_ATTENDANCE,
            HrPermission.SELF_CHECK_IN),
        service.permissionsFor(access(false, "CASHIER", true), USER, SHOP));
  }

  @Test
  void anOldSavedGridGetsTheDefaultOfAPermissionAddedLater() {
    HrRolePermissions grid = new HrRolePermissions();
    grid.setRoles(Map.of(UserRole.ADMIN, List.of(HrPermission.VIEW_ATTENDANCE),
        UserRole.MANAGER, List.of(), UserRole.CASHIER, List.of()));

    for (UserRole role : HrAccessService.GRID_ROLES) {
      assertTrue(HrAccessService.rowFor(role, grid).contains(HrPermission.SELF_CHECK_IN),
          role + " gets the SELF_CHECK_IN default");
    }
    // SEND_NOTICES came later too: Admin and Manager get it by default, Cashier does not;
    // nothing else is added: the ten known permissions keep what was stored
    assertEquals(EnumSet.of(HrPermission.VIEW_ATTENDANCE, HrPermission.SELF_CHECK_IN,
            HrPermission.SEND_NOTICES),
        HrAccessService.rowFor(UserRole.ADMIN, grid));
    assertEquals(EnumSet.of(HrPermission.SELF_CHECK_IN, HrPermission.SEND_NOTICES),
        HrAccessService.rowFor(UserRole.MANAGER, grid));
    assertEquals(EnumSet.of(HrPermission.SELF_CHECK_IN),
        HrAccessService.rowFor(UserRole.CASHIER, grid));
  }

  @Test
  void aGridSavedKnowingSendNoticesKeepsItUntickedButOneSavedBeforeGetsTheDefault() {
    HrRolePermissions knows = new HrRolePermissions();
    knows.setRoles(Map.of(UserRole.MANAGER, List.of(HrPermission.VIEW_ATTENDANCE)));
    knows.setKnownPermissions(List.of(HrPermission.values()));
    assertFalse(HrAccessService.rowFor(UserRole.MANAGER, knows).contains(HrPermission.SEND_NOTICES));

    HrRolePermissions before = new HrRolePermissions();
    before.setRoles(Map.of(UserRole.MANAGER, List.of(HrPermission.VIEW_ATTENDANCE)));
    before.setKnownPermissions(EnumSet.complementOf(EnumSet.of(HrPermission.SEND_NOTICES))
        .stream().toList());
    assertTrue(HrAccessService.rowFor(UserRole.MANAGER, before).contains(HrPermission.SEND_NOTICES));
  }

  @Test
  void aGridSavedKnowingSelfCheckInKeepsItUnticked() {
    HrRolePermissions grid = new HrRolePermissions();
    grid.setRoles(Map.of(UserRole.CASHIER, List.of()));
    grid.setKnownPermissions(List.of(HrPermission.values()));

    assertTrue(HrAccessService.rowFor(UserRole.CASHIER, grid).isEmpty());
  }

  @Test
  void withoutAStoredRowTheR14DefaultsApply() {
    when(rolePermissionsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());

    assertEquals(EnumSet.complementOf(EnumSet.of(HrPermission.MANAGE_SETTINGS)),
        service.permissionsFor(access(false, "ADMIN", null), USER, SHOP));
    assertEquals(EnumSet.of(HrPermission.VIEW_ATTENDANCE, HrPermission.MARK_ATTENDANCE,
            HrPermission.APPROVE_LEAVE, HrPermission.VIEW_EMPLOYEES, HrPermission.SELF_CHECK_IN,
            HrPermission.SEND_NOTICES),
        service.permissionsFor(access(false, "MANAGER", true), USER, SHOP));
    assertEquals(EnumSet.of(HrPermission.SELF_CHECK_IN),
        service.permissionsFor(access(false, "CASHIER", true), USER, SHOP));
  }

  @Test
  void anOwnerRoleWithoutTheOwnerRelationshipGetsNothing() {
    when(rolePermissionsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());

    assertTrue(service.permissionsFor(access(false, "OWNER", true), USER, SHOP).isEmpty());
  }

  /** worker-app R2.3: WORKER has no row in the grid and fails closed whatever the grid says. */
  @Test
  void workerIsNotAGridRoleAndGetsNoPermission() {
    assertEquals(List.of(UserRole.ADMIN, UserRole.MANAGER, UserRole.CASHIER),
        HrAccessService.GRID_ROLES, "GRID_ROLES must not grow to include WORKER");
    assertFalse(HrAccessService.DEFAULT_ROWS.containsKey(UserRole.WORKER));

    // a grid document hand-edited to carry a WORKER row still grants nothing
    HrRolePermissions grid = new HrRolePermissions();
    grid.setRoles(Map.of(UserRole.WORKER, List.of(HrPermission.values())));
    assertTrue(HrAccessService.rowFor(UserRole.WORKER, grid).isEmpty());
    assertTrue(HrAccessService.rowFor(UserRole.WORKER, null).isEmpty());
    assertTrue(HrAccessService.resolve(false, true, UserRole.WORKER, USER, grid).isEmpty());

    // and through the service, with hr on or absent, without a grid read being needed to decide
    when(rolePermissionsRepository.findByShopId(SHOP)).thenReturn(Optional.of(grid));
    assertTrue(service.permissionsFor(access(false, "WORKER", true), USER, SHOP).isEmpty());
    assertTrue(service.permissionsFor(access(false, "WORKER", null), USER, SHOP).isEmpty());
    assertTrue(service.permissionsFor(access(false, "WORKER", false), USER, SHOP).isEmpty());
  }

  @Test
  void theInterceptorsAccessIsReusedForTheSameRequest() {
    ShopAccessResponse cached = access(true, "OWNER", true);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute("userId", USER);
    request.setAttribute("shopId", SHOP);
    request.setAttribute(RbacService.ACCESS_ATTRIBUTE, cached);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

    assertSame(cached, service.shopAccess(USER, SHOP));
    verify(rbacService, never()).getEffectiveAccess(anyString(), anyString());
  }

  @Test
  void accessForAnotherShopIsResolvedAfresh() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute("userId", USER);
    request.setAttribute("shopId", "other-shop");
    request.setAttribute(RbacService.ACCESS_ATTRIBUTE, access(true, "OWNER", true));
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    ShopAccessResponse fresh = access(false, "CASHIER", true);
    when(rbacService.getEffectiveAccess(USER, SHOP)).thenReturn(fresh);

    assertSame(fresh, service.shopAccess(USER, SHOP));
  }

  @Test
  void withoutARequestTheAccessIsResolved() {
    ShopAccessResponse fresh = access(false, "MANAGER", true);
    when(rbacService.getEffectiveAccess(USER, SHOP)).thenReturn(fresh);

    assertSame(fresh, service.shopAccess(USER, SHOP));
  }

  @Test
  void theLinkedEmployeeIsFoundByShopAndCaller() {
    when(employeeRepository.findByShopIdAndUserId(SHOP, USER)).thenReturn(Optional.empty());

    assertNull(service.linkedEmployeeId(USER, SHOP));
  }

  private static HrRolePermissions gridWithOwnRow(UserRole role, HrPermission... permissions) {
    HrRolePermissions grid = new HrRolePermissions();
    grid.setMembers(List.of(new HrRolePermissions.MemberRow(
        USER, role, List.of(permissions), List.copyOf(HrAccessService.LEGACY_KNOWN))));
    return grid;
  }

  @Test
  void aPersonsOwnPermissionsReplaceTheirRolesRow() {
    when(rolePermissionsRepository.findByShopId(SHOP)).thenReturn(
        Optional.of(gridWithOwnRow(UserRole.MANAGER, HrPermission.MANAGE_ADVANCES)));

    // closed (salaries, employees); the two permissions the screen did not show follow the role
    assertEquals(EnumSet.of(HrPermission.MANAGE_ADVANCES, HrPermission.VIEW_SALARIES,
            HrPermission.VIEW_EMPLOYEES, HrPermission.SELF_CHECK_IN, HrPermission.SEND_NOTICES),
        service.permissionsFor(access(false, "MANAGER", true), USER, SHOP));
    // somebody else with the same role keeps the role's row
    assertEquals(HrAccessService.DEFAULT_ROWS.get(UserRole.MANAGER),
        service.permissionsFor(access(false, "MANAGER", true), "user-2", SHOP));
  }

  @Test
  void ownPermissionsStopCountingWhenTheRoleChanges() {
    HrRolePermissions grid = gridWithOwnRow(UserRole.ADMIN, HrPermission.RUN_PAYROLL);

    assertEquals(EnumSet.of(HrPermission.SELF_CHECK_IN),
        HrAccessService.resolve(false, true, UserRole.CASHIER, USER, grid));
  }

  @Test
  void ownPermissionsNeverReachASwitchedOffMemberOrAWorker() {
    assertTrue(HrAccessService.resolve(false, false, UserRole.MANAGER, USER,
        gridWithOwnRow(UserRole.MANAGER, HrPermission.RUN_PAYROLL)).isEmpty());
    assertTrue(HrAccessService.resolve(false, true, UserRole.WORKER, USER,
        gridWithOwnRow(UserRole.WORKER, HrPermission.RUN_PAYROLL)).isEmpty());
  }

  @Test
  void aPermissionAddedLaterNeverBringsBackWhatItNeeds() {
    HrRolePermissions grid = new HrRolePermissions();
    grid.setMembers(List.of(new HrRolePermissions.MemberRow(USER, UserRole.ADMIN,
        List.of(HrPermission.VIEW_EMPLOYEES),
        List.of(HrPermission.VIEW_EMPLOYEES, HrPermission.VIEW_SALARIES))));

    Set<HrPermission> row = HrAccessService.resolve(false, true, UserRole.ADMIN, USER, grid);

    assertFalse(row.contains(HrPermission.VIEW_SALARIES));
    assertFalse(row.contains(HrPermission.RUN_PAYROLL));
  }
}
