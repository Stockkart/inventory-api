package com.inventory.hr.service;

import static com.inventory.hr.HrTestFixtures.SHOP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.api.port.PlanFeaturePort;
import com.inventory.hr.domain.model.AttendanceRequest;
import com.inventory.hr.domain.model.LeaveRequest;
import com.inventory.hr.domain.model.ProfileChangeRequest;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.LeaveRequestStatus;
import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import java.util.EnumSet;
import java.util.Set;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;
import com.inventory.hr.api.port.ShopNamePort;
import com.inventory.hr.domain.model.DevicePairing;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.WorkerJoinRequest;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.WorkerJoinStatus;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.WorkerJoinRequestRepository;
import com.inventory.hr.rest.dto.response.HrAccountNotificationsResponse;
import com.inventory.hr.rest.dto.response.HrNotificationResponse;
import com.inventory.hr.rest.dto.response.PairingStateResponse;
import com.inventory.hr.rest.dto.response.WorkerStateResponse;
import com.inventory.hr.rest.dto.response.WorkerStateResponse.State;
import com.inventory.user.api.WorkerAccounts;
import com.inventory.user.api.WorkerAccounts.AccountView;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Worker-app R3.10, R5.5, R5.6, R6.1, R6.4, R6.5, R10.1. */
@ExtendWith(MockitoExtension.class)
class WorkerStateServiceTest {

  /** 2025-04-09 14:42 IST. */
  private static final Instant NOW = Instant.parse("2025-04-09T09:12:00Z");
  private static final String WORKER = "user-w";
  private static final String EMP = "emp-15";

  @Mock private WorkerAccounts workerAccounts;
  @Mock private EmployeeRepository employeeRepository;
  @Mock private WorkerJoinRequestRepository requestRepository;
  @Mock private DevicePairingService pairingService;
  @Mock private PunchDayService punchDays;
  @Mock private HrSettingsService settingsService;
  @Mock private HrNotificationService notificationService;
  @Mock private ShopNamePort shopNamePort;
  @Mock private NoticeService noticeService;
  @Mock private HrAccessService hrAccessService;
  @Mock private PlanFeaturePort planFeaturePort;
  @Mock private MongoTemplate mongoTemplate;
  @InjectMocks private WorkerStateService service;

  @BeforeEach
  void setUp() {
    service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
    // the real Team rule over mocked reads, so the cases below pin it end to end
    TeamAccessService teamAccess = new TeamAccessService();
    ReflectionTestUtils.setField(teamAccess, "hrAccessService", hrAccessService);
    ReflectionTestUtils.setField(teamAccess, "planFeaturePort", planFeaturePort);
    ReflectionTestUtils.setField(teamAccess, "mongoTemplate", mongoTemplate);
    ReflectionTestUtils.setField(teamAccess, "queryRunner", new HrQueryRunner());
    ReflectionTestUtils.setField(service, "teamAccessService", teamAccess);
    lenient().when(shopNamePort.getShopName(SHOP)).thenReturn("Sri Ganesh Stores");
    lenient().when(notificationService.listForAccount(anyString(), eq(3)))
        .thenReturn(new HrAccountNotificationsResponse(List.of(), 0));
    lenient().when(employeeRepository.findByUserIdAndStatus(anyString(), eq(EmployeeStatus.ACTIVE)))
        .thenReturn(List.of());
    lenient().when(requestRepository.findFirstByUserIdAndStatusIn(anyString(), any()))
        .thenReturn(Optional.empty());
    lenient().when(requestRepository
            .findFirstByUserIdAndDecidedAtAfterOrderByDecidedAtDesc(anyString(), any()))
        .thenReturn(Optional.empty());
  }

  // ---- fixtures ------------------------------------------------------------------------------

  private static AccountView worker() {
    return new AccountView(WORKER, "Priya Sharma", "priya@example.com", "9876543210", "WORKER",
        null, true);
  }

  private static AccountView workerIn(String shopId) {
    return new AccountView(WORKER, "Priya Sharma", "priya@example.com", "9876543210", "WORKER",
        shopId, true);
  }

  private static AccountView cashier() {
    return new AccountView("user-c", "Ravi", "ravi@example.com", null, "CASHIER", SHOP, false);
  }

  private static Employee employee(String shopId, String userId) {
    Employee e = new Employee();
    e.setId(EMP);
    e.setShopId(shopId);
    e.setCode("EMP-015");
    e.setName("Priya Sharma");
    e.setUserId(userId);
    e.setJoinDate("2025-04-01");
    e.setStatus(EmployeeStatus.ACTIVE);
    return e;
  }

  private static WorkerJoinRequest pending() {
    WorkerJoinRequest r = new WorkerJoinRequest();
    r.setId("req-1");
    r.setShopId(SHOP);
    r.setUserId(WORKER);
    r.setStatus(WorkerJoinStatus.PENDING);
    r.setRequestedAt(NOW.minus(Duration.ofHours(2)));
    return r;
  }

  private static WorkerJoinRequest decided(WorkerJoinStatus status, Instant decidedAt,
      String reason) {
    WorkerJoinRequest r = new WorkerJoinRequest();
    r.setId("req-0");
    r.setShopId(SHOP);
    r.setUserId(WORKER);
    r.setStatus(status);
    r.setDecidedAt(decidedAt);
    r.setRejectionReason(reason);
    return r;
  }

  private static Punch punch(String id, Instant at) {
    Punch p = new Punch();
    p.setId(id);
    p.setShopId(SHOP);
    p.setEmployeeId(EMP);
    p.setAt(at);
    p.setLocalDate("2025-04-09");
    return p;
  }

  private static HrNotificationResponse note(String id, boolean read) {
    return new HrNotificationResponse(id, HrNotificationType.JOIN_REQUEST_APPROVED, null, "req-1",
        "Sri Ganesh Stores accepted you", NOW, read, null, null, null);
  }

  private void signedIn(AccountView account) {
    when(workerAccounts.account(account.userId())).thenReturn(Optional.of(account));
    lenient().when(workerAccounts.hasPhoto(account.userId())).thenReturn(false);
  }

  private void active(AccountView account, Employee employee) {
    signedIn(account);
    when(employeeRepository.findByUserIdAndStatus(account.userId(), EmployeeStatus.ACTIVE))
        .thenReturn(List.of(employee));
    lenient().when(pairingService.activePairing(employee.getShopId(), employee.getId()))
        .thenReturn(Optional.empty());
    lenient().when(punchDays.punchesOf(employee.getShopId(), employee.getId(), "2025-04-09"))
        .thenReturn(List.of());
  }

  // ---- the four states, in R6.1 order --------------------------------------------------------

  @Test
  void noShopWhenNothingLinksTheAccountAnywhere() {
    signedIn(worker());

    WorkerStateResponse r = service.state(WORKER);

    assertEquals(State.NO_SHOP, r.getState());
    assertEquals(WORKER, r.getAccount().getUserId());
    assertEquals("Priya Sharma", r.getAccount().getName());
    assertEquals("priya@example.com", r.getAccount().getEmail());
    assertEquals("9876543210", r.getAccount().getPhone());
    assertEquals("WORKER", r.getAccount().getRole());
    assertNull(r.getAccount().getPhotoUrl());
    assertNull(r.getRequest());
    assertNull(r.getLastOutcome());
    assertNull(r.getShop());
    assertNull(r.getEmployee());
    assertNull(r.getPairing());
    assertNull(r.getToday());
    assertEquals(List.of(), r.getModules());
    assertEquals(NOW, r.getServerTime());
    assertEquals(0, r.getNotifications().getUnread());
    assertEquals(List.of(), r.getNotifications().getTop());
  }

  @Test
  void pendingWhenOneRequestIsOpen() {
    signedIn(worker());
    when(requestRepository.findFirstByUserIdAndStatusIn(WORKER, WorkerStateService.OPEN))
        .thenReturn(Optional.of(pending()));

    WorkerStateResponse r = service.state(WORKER);

    assertEquals(State.PENDING, r.getState());
    assertEquals("req-1", r.getRequest().getId());
    assertEquals("Sri Ganesh Stores", r.getRequest().getShopName());
    assertEquals(WorkerJoinStatus.PENDING, r.getRequest().getStatus());
    assertEquals(NOW.minus(Duration.ofHours(2)), r.getRequest().getRequestedAt());
    assertEquals(List.of(), r.getModules());
    assertNull(r.getLastOutcome());
    assertNull(r.getShop());
    assertNull(r.getToday());
    // a pending request never looks for a past decision
    verify(requestRepository, never())
        .findFirstByUserIdAndDecidedAtAfterOrderByDecidedAtDesc(anyString(), any());
  }

  /** Team-app-fixes R12.1: the Notices tile badge comes with the state, ACTIVE only. */
  @Test
  void activeCarriesTheUnreadNoticeCount() {
    active(workerIn(SHOP), employee(SHOP, WORKER));
    when(noticeService.unreadOwn(SHOP, WORKER)).thenReturn(2L);

    assertEquals(2L, service.state(WORKER).getUnreadNotices());
  }

  @Test
  void activeWhenALinkedActiveEmployeeExists() {
    active(workerIn(SHOP), employee(SHOP, WORKER));
    when(workerAccounts.hasPhoto(WORKER)).thenReturn(true);

    WorkerStateResponse r = service.state(WORKER);

    assertEquals(State.ACTIVE, r.getState());
    assertEquals(SHOP, r.getShop().getShopId());
    assertEquals("Sri Ganesh Stores", r.getShop().getShopName());
    assertEquals(EMP, r.getEmployee().getEmployeeId());
    assertEquals("EMP-015", r.getEmployee().getCode());
    assertEquals("Priya Sharma", r.getEmployee().getName());
    assertEquals("2025-04-01", r.getEmployee().getJoinDate());
    assertEquals(EmployeeStatus.ACTIVE, r.getEmployee().getStatus());
    assertEquals(List.of("ATTENDANCE", "HISTORY", "LEAVE", "NOTICES", "PAY", "PROFILE"), r.getModules());
    assertEquals("/api/v1/users/user-w/photo", r.getAccount().getPhotoUrl());
    assertNull(r.getRequest());
    assertNull(r.getLastOutcome());
    assertNotNull(r.getPairing());
    assertNotNull(r.getToday());
    // ACTIVE is decided before any request is read (R6.1 order)
    verify(requestRepository, never()).findFirstByUserIdAndStatusIn(anyString(), any());
  }

  @Test
  void activeBeatsAnOpenRequest() {
    active(workerIn(SHOP), employee(SHOP, WORKER));
    lenient().when(requestRepository.findFirstByUserIdAndStatusIn(WORKER, WorkerStateService.OPEN))
        .thenReturn(Optional.of(pending()));

    assertEquals(State.ACTIVE, service.state(WORKER).getState());
  }

  @Test
  void aStaffAccountWithALinkedEmployeeIsActiveLikeAWorker() {
    Employee e = employee(SHOP, "user-c");
    active(cashier(), e);

    WorkerStateResponse r = service.state("user-c");

    assertEquals(State.ACTIVE, r.getState());
    assertEquals("CASHIER", r.getAccount().getRole());
    assertEquals(List.of("ATTENDANCE", "HISTORY", "LEAVE", "NOTICES", "PAY", "PROFILE"), r.getModules());
    assertNull(r.getAccount().getPhone());
  }

  @Test
  void aStaffAccountWithoutAnEmployeeIsBlockedNotOfferedJoin() {
    signedIn(cashier());

    WorkerStateResponse r = service.state("user-c");

    assertEquals(State.STAFF_NO_EMPLOYEE, r.getState());
    assertEquals(List.of(), r.getModules());
    assertNull(r.getRequest());
    assertNull(r.getLastOutcome());
    assertNull(r.getShop());
    assertNull(r.getEmployee());
    verify(requestRepository, never())
        .findFirstByUserIdAndDecidedAtAfterOrderByDecidedAtDesc(anyString(), any());
  }

  @Test
  void aStaffAccountWithAnOpenRequestIsPendingBeforeBlocked() {
    signedIn(cashier());
    when(requestRepository.findFirstByUserIdAndStatusIn("user-c", WorkerStateService.OPEN))
        .thenReturn(Optional.of(pending()));

    assertEquals(State.PENDING, service.state("user-c").getState());
  }

  @Test
  void anExitedEmployeeDoesNotMakeTheAccountActive() {
    signedIn(worker());
    // the ACTIVE finder is the only one asked; an EXITED record is never returned by it
    when(employeeRepository.findByUserIdAndStatus(WORKER, EmployeeStatus.ACTIVE))
        .thenReturn(List.of());

    assertEquals(State.NO_SHOP, service.state(WORKER).getState());
    verify(employeeRepository, never()).findByUserIdAndStatus(WORKER, EmployeeStatus.EXITED);
  }

  @Test
  void theEmployeeInTheAccountsOwnShopWinsWhenTwoAreLinked() {
    Employee other = employee("shop-9", WORKER);
    other.setId("emp-99");
    Employee own = employee(SHOP, WORKER);
    signedIn(workerIn(SHOP));
    when(employeeRepository.findByUserIdAndStatus(WORKER, EmployeeStatus.ACTIVE))
        .thenReturn(List.of(other, own));
    when(pairingService.activePairing(SHOP, EMP)).thenReturn(Optional.empty());
    when(punchDays.punchesOf(SHOP, EMP, "2025-04-09")).thenReturn(List.of());

    WorkerStateResponse r = service.state(WORKER);

    assertEquals(SHOP, r.getShop().getShopId());
    assertEquals(EMP, r.getEmployee().getEmployeeId());
  }

  // ---- lastOutcome window --------------------------------------------------------------------

  @Test
  void aRejection89DaysAgoIsShownWithItsReason() {
    signedIn(worker());
    Instant decidedAt = NOW.minus(Duration.ofDays(89));
    when(requestRepository.findFirstByUserIdAndDecidedAtAfterOrderByDecidedAtDesc(WORKER,
        NOW.minus(Duration.ofDays(90))))
        .thenReturn(Optional.of(decided(WorkerJoinStatus.REJECTED, decidedAt, "Not hiring now")));

    WorkerStateResponse r = service.state(WORKER);

    assertEquals(State.NO_SHOP, r.getState());
    assertEquals("req-0", r.getLastOutcome().getId());
    assertEquals(WorkerJoinStatus.REJECTED, r.getLastOutcome().getStatus());
    assertEquals("Sri Ganesh Stores", r.getLastOutcome().getShopName());
    assertEquals("Not hiring now", r.getLastOutcome().getReason());
    assertEquals(decidedAt, r.getLastOutcome().getDecidedAt());
  }

  @Test
  void aRejection91DaysAgoIsOutsideTheWindow() {
    signedIn(worker());
    // the repository is asked only for decisions after now − 90 d, so the 91-day row is not found
    when(requestRepository.findFirstByUserIdAndDecidedAtAfterOrderByDecidedAtDesc(WORKER,
        NOW.minus(Duration.ofDays(90)))).thenReturn(Optional.empty());

    WorkerStateResponse r = service.state(WORKER);

    assertEquals(State.NO_SHOP, r.getState());
    assertNull(r.getLastOutcome());
    verify(requestRepository).findFirstByUserIdAndDecidedAtAfterOrderByDecidedAtDesc(WORKER,
        NOW.minus(Duration.ofDays(90)));
  }

  @Test
  void aWithdrawalIsShownWithoutAReason() {
    signedIn(worker());
    when(requestRepository.findFirstByUserIdAndDecidedAtAfterOrderByDecidedAtDesc(eq(WORKER),
        any())).thenReturn(Optional.of(decided(WorkerJoinStatus.WITHDRAWN,
        NOW.minus(Duration.ofDays(1)), null)));

    WorkerStateResponse.LastOutcome o = service.state(WORKER).getLastOutcome();

    assertEquals(WorkerJoinStatus.WITHDRAWN, o.getStatus());
    assertNull(o.getReason());
  }

  @Test
  void anApprovalIsNeverALastOutcome() {
    // approved, then left the shop: the Join screen shows no card
    signedIn(worker());
    when(requestRepository.findFirstByUserIdAndDecidedAtAfterOrderByDecidedAtDesc(eq(WORKER),
        any())).thenReturn(Optional.of(decided(WorkerJoinStatus.APPROVED,
        NOW.minus(Duration.ofDays(1)), null)));

    assertNull(service.state(WORKER).getLastOutcome());
  }

  @Test
  void lastOutcomeIsOnlyLookedUpInNoShop() {
    active(workerIn(SHOP), employee(SHOP, WORKER));

    assertNull(service.state(WORKER).getLastOutcome());
    verify(requestRepository, never())
        .findFirstByUserIdAndDecidedAtAfterOrderByDecidedAtDesc(anyString(), any());
  }

  // ---- pairing -------------------------------------------------------------------------------

  @Test
  void notPairedWhenTheEmployeeHasNoActivePairing() {
    active(workerIn(SHOP), employee(SHOP, WORKER));

    WorkerStateResponse.Pairing p = service.state(WORKER).getPairing();

    assertEquals(PairingStateResponse.State.NOT_PAIRED, p.getState());
    assertNull(p.getPairingId());
  }

  @Test
  void pairedCarriesThePairingId() {
    active(workerIn(SHOP), employee(SHOP, WORKER));
    DevicePairing pairing = new DevicePairing();
    pairing.setId("pairing-7");
    when(pairingService.activePairing(SHOP, EMP)).thenReturn(Optional.of(pairing));

    WorkerStateResponse.Pairing p = service.state(WORKER).getPairing();

    assertEquals(PairingStateResponse.State.PAIRED, p.getState());
    assertEquals("pairing-7", p.getPairingId());
  }

  // ---- today's line --------------------------------------------------------------------------

  @Test
  void todayWithoutPunchesIsNotCheckedIn() {
    active(workerIn(SHOP), employee(SHOP, WORKER));

    WorkerStateResponse.Today t = service.state(WORKER).getToday();

    assertEquals("2025-04-09", t.getDate());
    assertNull(t.getIn());
    assertNull(t.getOut());
    assertEquals(PunchDirection.IN, t.getNextDirection());
  }

  @Test
  void todayWithOnePunchShowsInOnly() {
    active(workerIn(SHOP), employee(SHOP, WORKER));
    when(punchDays.punchesOf(SHOP, EMP, "2025-04-09"))
        .thenReturn(List.of(punch("p1", Instant.parse("2025-04-09T03:42:00Z"))));

    WorkerStateResponse.Today t = service.state(WORKER).getToday();

    assertEquals("09:12", t.getIn());
    assertNull(t.getOut());
    assertEquals(PunchDirection.OUT, t.getNextDirection());
  }

  @Test
  void todayCountsAPunchMinutesAfterTheLastOne() {
    active(workerIn(SHOP), employee(SHOP, WORKER));
    when(punchDays.punchesOf(SHOP, EMP, "2025-04-09")).thenReturn(List.of(
        punch("p1", Instant.parse("2025-04-09T03:42:00Z")),
        // 2 minutes later: the check-out (team-app-fixes R13.1)
        punch("p2", Instant.parse("2025-04-09T03:44:00Z")),
        punch("p3", Instant.parse("2025-04-09T12:35:00Z"))));

    WorkerStateResponse.Today t = service.state(WORKER).getToday();

    assertEquals("09:12", t.getIn());
    assertEquals("09:14", t.getOut());
    // the third punch opened a new session: the next punch is a check-out
    assertEquals(PunchDirection.OUT, t.getNextDirection());
    assertEquals(2, t.getWorkedMinutes());
    assertEquals(2, t.getSessions().size());
  }

  // employee-shifts S6.3: the app reads a night shift's work date and a correction's next morning
  @Test
  void nightDaysListTheRequestWindowsDaysThatCrossMidnight() {
    Employee e = employee(SHOP, WORKER);
    e.setShiftChanges(List.of(new Employee.ShiftChange("2025-04-07", "night", NOW, "owner")));
    HrSettings settings = new HrSettings();
    settings.setShifts(List.of(new HrSettings.Shift("night", "Night", "22:00", "06:00", null,
        null, null, null)));
    when(settingsService.effectiveSettings(SHOP)).thenReturn(settings);
    active(workerIn(SHOP), e);

    WorkerStateResponse r = service.state(WORKER);

    // the 7th to the 9th are on the night shift; the days before use the shop's hours
    assertEquals(List.of(new WorkerStateResponse.NightDay("2025-04-09", "14:00"),
        new WorkerStateResponse.NightDay("2025-04-08", "14:00"),
        new WorkerStateResponse.NightDay("2025-04-07", "14:00")), r.getNightDays());
    // one settings read serves the work date and the night days
    verify(settingsService, org.mockito.Mockito.times(1)).effectiveSettings(SHOP);
  }

  @Test
  void sameDayHoursSendNoNightDays() {
    active(workerIn(SHOP), employee(SHOP, WORKER));

    assertNull(service.state(WORKER).getNightDays());
  }

  @Test
  void todayIsReadOnlyForActive() {
    signedIn(worker());

    assertNull(service.state(WORKER).getToday());
    verify(punchDays, never()).punchesOf(anyString(), anyString(), anyString());
    verify(pairingService, never()).activePairing(anyString(), anyString());
  }

  // ---- notifications -------------------------------------------------------------------------

  @Test
  void bannerStackIsTheUnreadRowsNewestFirstAtMostThreeWithTheTotal() {
    signedIn(worker());
    when(notificationService.listForAccount(WORKER, 3)).thenReturn(
        new HrAccountNotificationsResponse(
            List.of(note("n5", false), note("n4", false), note("n3", false)), 5));

    WorkerStateResponse.Notifications n = service.state(WORKER).getNotifications();

    assertEquals(5, n.getUnread());
    assertEquals(List.of("n5", "n4", "n3"),
        n.getTop().stream().map(HrNotificationResponse::getId).toList());
    assertTrue(n.getTop().stream().noneMatch(HrNotificationResponse::isRead));
  }

  @Test
  void readRowsNeverFillTheBannerStack() {
    signedIn(worker());
    // one unread, the page padded with read rows: the stack shows the unread one only
    when(notificationService.listForAccount(WORKER, 3)).thenReturn(
        new HrAccountNotificationsResponse(
            List.of(note("n1", false), note("n0", true), note("n-1", true)), 1));

    WorkerStateResponse.Notifications n = service.state(WORKER).getNotifications();

    assertEquals(1, n.getUnread());
    assertEquals(1, n.getTop().size());
    assertEquals("n1", n.getTop().get(0).getId());
  }

  @Test
  void notificationsArePresentInEveryState() {
    active(workerIn(SHOP), employee(SHOP, WORKER));
    when(notificationService.listForAccount(WORKER, 3)).thenReturn(
        new HrAccountNotificationsResponse(List.of(note("n1", false)), 1));

    WorkerStateResponse r = service.state(WORKER);

    assertEquals(State.ACTIVE, r.getState());
    assertEquals(1, r.getNotifications().getUnread());
    assertFalse(r.getNotifications().getTop().isEmpty());
  }

  // ---- account -------------------------------------------------------------------------------

  @Test
  void anUnknownAccountIsNotAuthenticated() {
    when(workerAccounts.account("ghost")).thenReturn(Optional.empty());

    assertThrows(AuthenticationException.class, () -> service.state("ghost"));
    assertThrows(AuthenticationException.class, () -> service.state(null));
    assertThrows(AuthenticationException.class, () -> service.state(" "));
  }

  @Test
  void anUnknownShopNameFallsBackToYourShop() {
    active(workerIn("shop-x"), employee("shop-x", WORKER));
    when(shopNamePort.getShopName("shop-x")).thenReturn(null);

    assertEquals("your shop", service.state(WORKER).getShop().getShopName());
  }

  // ---- the Team section (team-app-manager R1, R6) ---------------------------------------------

  private static AccountView owner() {
    return new AccountView("user-o", "Suresh Rao", "suresh@example.com", "9876500001", "OWNER",
        SHOP, false);
  }

  private void permits(String userId, HrPermission... permissions) {
    Set<HrPermission> set = EnumSet.noneOf(HrPermission.class);
    set.addAll(List.of(permissions));
    when(hrAccessService.permissions(userId, SHOP)).thenReturn(set);
  }

  private void planAllows(boolean allows) {
    when(planFeaturePort.allows(SHOP, PlanFeature.BIOMETRIC_ATTENDANCE)).thenReturn(allows);
  }

  private void waiting(Class<?> type, long n) {
    lenient().when(mongoTemplate.count(any(Query.class), eq(type))).thenReturn(n);
  }

  @Test
  void anOwnerWithoutAnEmployeeGetsTheTeamSectionAndStaysStaffNoEmployee() {
    signedIn(owner());
    permits("user-o", HrPermission.values());
    planAllows(true);
    waiting(LeaveRequest.class, 2);
    waiting(AttendanceRequest.class, 1);
    waiting(ProfileChangeRequest.class, 1);
    waiting(WorkerJoinRequest.class, 0);

    WorkerStateResponse r = service.state("user-o");

    assertEquals(State.STAFF_NO_EMPLOYEE, r.getState(), "older apps keep showing Blocked (R1.4)");
    assertEquals(List.of(), r.getModules());
    WorkerStateResponse.Team team = r.getTeam();
    assertNotNull(team);
    assertEquals(SHOP, team.getShopId());
    assertEquals("Sri Ganesh Stores", team.getShopName());
    assertEquals(java.util.Arrays.stream(HrPermission.values()).map(Enum::name).toList(),
        team.getPermissions(), "every permission, enum order");
    assertEquals(List.of("SCAN_CARD", "APPROVALS", "TEAM_TODAY", "LEAVE_CALENDAR", "EMPLOYEES",
        "NOTICES_SEND", "PAYROLL", "ADVANCES"), team.getModules());
    assertEquals(4, team.getCounts().getApprovals());
  }

  @Test
  void aManagerWhoIsAlsoAnEmployeeIsActiveWithWorkerModulesAndTheTeamSection() {
    AccountView manager = new AccountView("user-m", "Imran", "imran@example.com", "9876500002",
        "MANAGER", SHOP, false);
    active(manager, employee(SHOP, "user-m"));
    permits("user-m", HrPermission.VIEW_ATTENDANCE, HrPermission.MARK_ATTENDANCE,
        HrPermission.APPROVE_LEAVE, HrPermission.VIEW_EMPLOYEES, HrPermission.SELF_CHECK_IN,
        HrPermission.SEND_NOTICES);
    planAllows(true);
    waiting(LeaveRequest.class, 3);
    waiting(AttendanceRequest.class, 2);

    WorkerStateResponse r = service.state("user-m");

    assertEquals(State.ACTIVE, r.getState());
    assertEquals(List.of("ATTENDANCE", "HISTORY", "LEAVE", "NOTICES", "PAY", "PROFILE"),
        r.getModules());
    assertEquals(List.of("VIEW_ATTENDANCE", "MARK_ATTENDANCE", "APPROVE_LEAVE", "VIEW_EMPLOYEES",
        "SELF_CHECK_IN", "SEND_NOTICES"), r.getTeam().getPermissions());
    assertEquals(List.of("SCAN_CARD", "APPROVALS", "TEAM_TODAY", "LEAVE_CALENDAR", "EMPLOYEES",
        "NOTICES_SEND"),
        r.getTeam().getModules());
    assertEquals(5, r.getTeam().getCounts().getApprovals());
    // no ADD_EDIT_EMPLOYEES: the profile and join kinds cost no read
    verify(mongoTemplate, never()).count(any(Query.class), eq(ProfileChangeRequest.class));
    verify(mongoTemplate, never()).count(any(Query.class), eq(WorkerJoinRequest.class));
  }

  @Test
  void selfCheckInAloneGivesNoTeamSectionAndNoPlanRead() {
    signedIn(cashier());
    permits("user-c", HrPermission.SELF_CHECK_IN);

    WorkerStateResponse r = service.state("user-c");

    assertEquals(State.STAFF_NO_EMPLOYEE, r.getState());
    assertNull(r.getTeam());
    verifyNoInteractions(planFeaturePort, mongoTemplate);
    verify(notificationService).listForAccount("user-c", 3);
  }

  @Test
  void aPlanWithoutTheFeatureGivesNoTeamSection() {
    signedIn(owner());
    permits("user-o", HrPermission.values());
    planAllows(false);

    assertNull(service.state("user-o").getTeam());
    verifyNoInteractions(mongoTemplate);
  }

  @Test
  void anExpiredPlanOrTrialGivesNoTeamSection() {
    signedIn(owner());
    permits("user-o", HrPermission.values());
    planAllows(true);
    when(planFeaturePort.expired(SHOP)).thenReturn(true);

    WorkerStateResponse r = service.state("user-o");

    assertNull(r.getTeam(), "the web routes the tiles call answer 402 PLAN_EXPIRED");
    assertEquals(State.STAFF_NO_EMPLOYEE, r.getState(), "so the app shows Blocked again");
    verifyNoInteractions(mongoTemplate);
  }

  @Test
  void aStaffAccountNoLongerInItsShopGetsNoTeamSection() {
    signedIn(owner());
    when(hrAccessService.permissions("user-o", SHOP))
        .thenThrow(new ValidationException("User does not have access to this shop"));

    WorkerStateResponse r = service.state("user-o");

    assertEquals(State.STAFF_NO_EMPLOYEE, r.getState());
    assertNull(r.getTeam());
  }

  @Test
  void aWorkerNeverGetsATeamSectionAndCostsNoTeamRead() {
    active(workerIn(SHOP), employee(SHOP, WORKER));

    WorkerStateResponse r = service.state(WORKER);

    assertNull(r.getTeam());
    verifyNoInteractions(hrAccessService, planFeaturePort, mongoTemplate);
    verify(notificationService).listForAccount(WORKER, 3);
  }

  @Test
  void eachKindIsCountedOnlyWithItsPermissionWithTheWebListsStatusFilters() {
    signedIn(owner());
    permits("user-o", HrPermission.VIEW_EMPLOYEES, HrPermission.ADD_EDIT_EMPLOYEES);
    planAllows(true);
    waiting(ProfileChangeRequest.class, 1);
    waiting(WorkerJoinRequest.class, 2);

    WorkerStateResponse r = service.state("user-o");

    assertEquals(List.of("APPROVALS", "EMPLOYEES"), r.getTeam().getModules());
    assertEquals(3, r.getTeam().getCounts().getApprovals());
    verify(mongoTemplate, never()).count(any(Query.class), eq(LeaveRequest.class));
    verify(mongoTemplate, never()).count(any(Query.class), eq(AttendanceRequest.class));
    ArgumentCaptor<Query> join = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).count(join.capture(), eq(WorkerJoinRequest.class));
    assertEquals(SHOP, join.getValue().getQueryObject().get("shopId"));
    assertEquals(WorkerJoinStatus.PENDING, join.getValue().getQueryObject().get("status"));
    assertEquals(HrQueryRunner.SCREEN_MAX_TIME_MS, join.getValue().getMeta().getMaxTimeMsec());
    ArgumentCaptor<Query> profile = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).count(profile.capture(), eq(ProfileChangeRequest.class));
    assertEquals(ProfileChangeStatus.PENDING, profile.getValue().getQueryObject().get("status"));
  }

  @Test
  void leaveCountsNewRequestsAndCancellationRequestsInOneRead() {
    signedIn(owner());
    permits("user-o", HrPermission.VIEW_ATTENDANCE, HrPermission.APPROVE_LEAVE);
    planAllows(true);
    waiting(LeaveRequest.class, 7);

    assertEquals(7, service.state("user-o").getTeam().getCounts().getApprovals());
    ArgumentCaptor<Query> leave = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).count(leave.capture(), eq(LeaveRequest.class));
    assertEquals(new org.bson.Document("$in",
            List.of(LeaveRequestStatus.PENDING, LeaveRequestStatus.CANCEL_REQUESTED)),
        leave.getValue().getQueryObject().get("status"));
  }

  @Test
  void theApprovalsBadgeIsCappedAt99() {
    signedIn(owner());
    permits("user-o", HrPermission.values());
    planAllows(true);
    waiting(LeaveRequest.class, 60);
    waiting(AttendanceRequest.class, 30);
    waiting(ProfileChangeRequest.class, 10);
    waiting(WorkerJoinRequest.class, 5);

    assertEquals(99, service.state("user-o").getTeam().getCounts().getApprovals());
  }

  @Test
  void withATeamSectionTheBannerStackCountsTheApproverRowsToo() {
    signedIn(owner());
    permits("user-o", HrPermission.VIEW_ATTENDANCE, HrPermission.APPROVE_LEAVE);
    planAllows(true);
    Set<HrNotificationType> types = HrNotificationService.approverTypesFor(
        EnumSet.of(HrPermission.VIEW_ATTENDANCE, HrPermission.APPROVE_LEAVE));
    when(notificationService.listForAccount("user-o", 3, SHOP, types)).thenReturn(
        new HrAccountNotificationsResponse(List.of(note("n1", false), note("n2", false)), 5));

    WorkerStateResponse.Notifications n = service.state("user-o").getNotifications();

    assertEquals(5, n.getUnread());
    assertEquals(2, n.getTop().size());
    verify(notificationService, never()).listForAccount("user-o", 3);
  }
}
