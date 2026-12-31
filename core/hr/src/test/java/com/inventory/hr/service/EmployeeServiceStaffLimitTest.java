package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.EntitlementException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.api.port.PlanFeaturePort;
import com.inventory.hr.api.port.StaffLimitPort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.WorkerJoinRequest;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.mapper.EmployeeMapper;
import com.inventory.hr.mapper.EmployeeMapperImpl;
import com.inventory.hr.rest.dto.request.ExitEmployeeRequest;
import com.inventory.hr.rest.dto.request.SaveEmployeeRequest;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.validation.EmployeeValidator;
import com.inventory.user.api.ShopOwners;
import com.inventory.user.rest.dto.response.ShopMemberSummaryDto;
import com.inventory.user.service.UserShopMembershipService;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;

/** Every employee save that can raise the staff count, against a plan of 3 that is full. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EmployeeServiceStaffLimitTest {

  private static final String SHOP = "shop-1";
  private static final String OWNER = "owner-1";

  @Mock private EmployeeRepository employeeRepository;
  @Mock private MongoTemplate mongoTemplate;
  @Spy private EmployeeMapper employeeMapper = new EmployeeMapperImpl();
  @Spy private EmployeeValidator validator = new EmployeeValidator();
  @Mock private HrPermissionGuard guard;
  @Mock private HrCounterService counterService;
  @Mock private UserShopMembershipService membershipService;
  @Mock private PeriodLockService periodLockService;
  @Mock private HrAuditService auditService;
  @Mock private DevicePairingService pairingService;
  @Mock private HrNotificationService notificationService;
  @Mock private HrSettingsService settingsService;
  @Mock private StaffLimitPort staffLimits;
  @Mock private ShopOwners shopOwners;
  @Mock private PlanFeaturePort planFeaturePort;
  @InjectMocks private EmployeeService service;

  @BeforeEach
  void fullShop() {
    StaffLimitGuard staffLimitGuard = new StaffLimitGuard();
    ReflectionTestUtils.setField(staffLimitGuard, "staffLimits", staffLimits);
    ReflectionTestUtils.setField(staffLimitGuard, "shopOwners", shopOwners);
    ReflectionTestUtils.setField(staffLimitGuard, "mongoTemplate", mongoTemplate);
    ReflectionTestUtils.setField(service, "staffLimitGuard", staffLimitGuard);
    when(guard.require(eq(OWNER), eq(SHOP), any(HrPermission[].class)))
        .thenReturn(EnumSet.allOf(HrPermission.class));
    when(guard.require(eq(OWNER), eq(SHOP), any(HrPermission.class)))
        .thenReturn(EnumSet.allOf(HrPermission.class));
    when(staffLimits.staffLimit(SHOP)).thenReturn(3);
    when(shopOwners.ownersOf(List.of(SHOP)))
        .thenReturn(Map.of(SHOP, new ShopOwners.ShopOwner(OWNER, "O", null, null)));
    count(3);
    when(membershipService.listActiveMembers(SHOP)).thenReturn(List.of(
        new ShopMemberSummaryDto(OWNER, "O", "OWNER", "OWNER"),
        new ShopMemberSummaryDto("u2", "M", "MANAGER", "INVITED")));
    when(counterService.nextEmployeeCode(SHOP)).thenReturn("EMP-004");
    when(employeeRepository.insert(any(Employee.class))).thenAnswer(i -> i.getArgument(0));
    when(employeeRepository.save(any(Employee.class))).thenAnswer(i -> i.getArgument(0));
  }

  private void count(long staff) {
    when(mongoTemplate.count(any(Query.class), eq(Employee.class))).thenReturn(staff);
  }

  private Employee stored(EmployeeStatus status, String exitDate, String userId) {
    Employee e = new Employee();
    e.setId("e1");
    e.setShopId(SHOP);
    e.setCode("EMP-001");
    e.setName("Ravi");
    e.setJoinDate("2025-04-10");
    e.setStatus(status);
    e.setExitDate(exitDate);
    e.setUserId(userId);
    e.setRevision(0L);
    when(employeeRepository.findByShopIdAndId(SHOP, "e1")).thenReturn(Optional.of(e));
    return e;
  }

  private static SaveEmployeeRequest request(String userId) {
    SaveEmployeeRequest r = new SaveEmployeeRequest();
    r.setName("Ravi");
    r.setJoinDate("2025-04-10");
    r.setCode("EMP-001");
    r.setRevision(0L);
    r.setUserId(userId);
    return r;
  }

  private static ExitEmployeeRequest leavingOn(String date) {
    ExitEmployeeRequest r = new ExitEmployeeRequest();
    r.setExitDate(date);
    return r;
  }

  private void assertRefused(Executable save) {
    assertEquals(ErrorCode.HR_STAFF_LIMIT_REACHED,
        assertThrows(EntitlementException.class, save).getErrorCode());
    verify(employeeRepository, never()).insert(any(Employee.class));
    verify(employeeRepository, never()).save(any(Employee.class));
  }

  @Test
  void whenExpiredTheLeavingDateCannotBeInTheFuture() {
    stored(EmployeeStatus.ACTIVE, null, null);
    when(planFeaturePort.expired(SHOP)).thenReturn(true);
    // an expired HR shop has no staff limit, so only this rule stops it keeping leavers on
    when(staffLimits.staffLimit(SHOP)).thenReturn(null);
    String tomorrow = HrDateUtils.format(HrDateUtils.today().plusDays(1));

    ValidationException e = assertThrows(ValidationException.class,
        () -> service.exit(OWNER, SHOP, "e1", leavingOn(tomorrow)));

    assertEquals("Leaving date must be today or earlier", e.getMessage());
    verify(employeeRepository, never()).save(any(Employee.class));
  }

  @Test
  void whenExpiredAnEmployeeCanBeMarkedAsLeftToday() {
    Employee ravi = stored(EmployeeStatus.ACTIVE, null, null);
    when(planFeaturePort.expired(SHOP)).thenReturn(true);

    service.exit(OWNER, SHOP, "e1", leavingOn(HrDateUtils.format(HrDateUtils.today())));

    assertEquals(EmployeeStatus.EXITED, ravi.getStatus());
  }

  @Test
  void theFourthStaffMemberIsRefused() {
    assertRefused(() -> service.create(OWNER, SHOP, request(null)));
    // a refused create must not use up an employee code
    verify(counterService, never()).nextEmployeeCode(SHOP);
  }

  @Test
  void theOwnersOwnRecordIsFree() {
    service.create(OWNER, SHOP, request(OWNER));

    verify(employeeRepository).insert(any(Employee.class));
  }

  @Test
  void approvingAJoinRequestIsRefusedAtTheLimit() {
    WorkerJoinRequest join = new WorkerJoinRequest();
    join.setUserId("worker-1");
    join.setSnapshot(new WorkerJoinRequest.Snapshot());
    join.getSnapshot().setName("Priya");

    assertRefused(() -> service.createFromJoinRequest(SHOP, OWNER, join));
  }

  @Test
  void aLeavingDateOnACountedEmployeeNeedsNoNewPlace() {
    stored(EmployeeStatus.ACTIVE, null, null);
    service.exit(OWNER, SHOP, "e1", leavingOn("2099-01-01"));
    // already counted until that date, so this is no new place
    verify(employeeRepository).save(any(Employee.class));
    verify(mongoTemplate, never()).count(any(Query.class), eq(Employee.class));
  }

  @Test
  void unlinkingTheOwnerAtTheLimitIsRefused() {
    stored(EmployeeStatus.ACTIVE, null, OWNER);

    assertRefused(() -> service.update(OWNER, SHOP, "e1", request(null)));
  }

  @Test
  void movingTheOwnersLoginAtTheLimitIsRefused() {
    stored(EmployeeStatus.ACTIVE, null, OWNER);

    assertRefused(() -> service.update(OWNER, SHOP, "e1", request("u2")));
  }

  @Test
  void movingALeavingDateIntoTheFutureAtTheLimitIsRefused() {
    stored(EmployeeStatus.EXITED, "2025-05-01", null);

    assertRefused(() -> service.exit(OWNER, SHOP, "e1", leavingOn("2099-01-01")));
  }

  @Test
  void anOverLimitShopCanStillEditAndMarkAsLeft() {
    count(9);
    Employee ravi = stored(EmployeeStatus.ACTIVE, null, null);
    when(employeeRepository.findByShopIdAndUserId(SHOP, "u2"))
        .thenReturn(Optional.empty(), Optional.of(ravi));
    // linking a counted, unlinked employee to a login adds nobody
    SaveEmployeeRequest renamed = request("u2");
    renamed.setName("Ravi K");

    service.update(OWNER, SHOP, "e1", renamed);
    service.exit(OWNER, SHOP, "e1", leavingOn("2025-05-01"));
    service.exitBySelf(SHOP, "u2");

    assertEquals("Ravi K", ravi.getName());
    assertEquals(EmployeeStatus.EXITED, ravi.getStatus());
  }
}
