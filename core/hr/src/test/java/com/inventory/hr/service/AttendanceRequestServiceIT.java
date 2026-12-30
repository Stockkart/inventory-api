package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceRequest;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrNotification;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayrollRun;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.AttendanceRequestReason;
import com.inventory.hr.domain.model.enums.AttendanceRequestStatus;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.PayrollRunStatus;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.domain.repository.AttendanceRequestRepository;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.HrSettingsRepository;
import com.inventory.hr.domain.repository.PunchRepository;
import com.inventory.hr.rest.dto.request.CreateAttendanceRequestRequest;
import com.inventory.hr.rest.dto.request.DecideAttendanceRequestRequest;
import com.inventory.hr.rest.dto.response.AttendanceRequestResponse;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.PayCycle;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Attendance requests against a real MongoDB (team-app-requests-notices R2): the worker asks, a
 * manager approves (punches with source REQUEST, the day derived as REQUEST) or rejects, both
 * sides are notified, and the refusals (a hand-made mark, a finalised month, the date window,
 * a request already decided) store nothing. Runs only with {@code -Dstockkart.test.mongo.uri=…}.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class AttendanceRequestServiceIT {

  private static final String MANAGER = "manager-1";
  private static HrMongoItSupport it;
  private static AttendanceRequestService service;
  private static WorkerPairingService pairing;
  private static LocalDate today;

  @BeforeAll
  static void setUp() {
    it = new HrMongoItSupport("attendancerequests");
    MongoRepositoryFactory repos = new MongoRepositoryFactory(it.template);
    pairing = mock(WorkerPairingService.class);
    HrPermissionGuard guard = mock(HrPermissionGuard.class);
    when(guard.require(anyString(), anyString(), any(HrPermission.class)))
        .thenReturn(java.util.EnumSet.allOf(HrPermission.class));
    PeriodLockService lock = new PeriodLockService();
    ReflectionTestUtils.setField(lock, "mongoTemplate", it.template);
    ReflectionTestUtils.setField(lock, "settingsRepository",
        repos.getRepository(HrSettingsRepository.class));
    ReflectionTestUtils.setField(lock, "hrAccessService", HrMongoItSupport.allPermissions());

    service = new AttendanceRequestService();
    ReflectionTestUtils.setField(service, "workerPairingService", pairing);
    ReflectionTestUtils.setField(service, "requestRepository",
        repos.getRepository(AttendanceRequestRepository.class));
    ReflectionTestUtils.setField(service, "employeeRepository",
        repos.getRepository(EmployeeRepository.class));
    ReflectionTestUtils.setField(service, "punchRepository",
        repos.getRepository(PunchRepository.class));
    ReflectionTestUtils.setField(service, "punchDays", it.punchDays);
    ReflectionTestUtils.setField(service, "attendanceService", it.attendance);
    ReflectionTestUtils.setField(service, "periodLockService", lock);
    ReflectionTestUtils.setField(service, "settingsService", it.settings);
    ReflectionTestUtils.setField(service, "guard", guard);
    ReflectionTestUtils.setField(service, "notificationService", it.notifications);
    ReflectionTestUtils.setField(service, "mongoTemplate", it.template);
    ReflectionTestUtils.setField(service, "metrics", it.metrics);
    // 14:00 IST, so morning times today are in the past
    today = HrDateUtils.today();
    service.setClock(Clock.fixed(ZonedDateTime.of(today, java.time.LocalTime.of(14, 0),
        HrDateUtils.ZONE).toInstant(), ZoneOffset.UTC));
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  private static Employee worker(String shop, String userId) {
    HrSettings s = new HrSettings();
    s.setShopId(shop);
    it.template.insert(s);
    Employee e = it.employee(shop, "EMP-001", "Asha", userId);
    when(pairing.linkedActiveEmployee(userId)).thenReturn(e);
    return e;
  }

  private static CreateAttendanceRequestRequest ask(LocalDate day, String in, String out) {
    CreateAttendanceRequestRequest r = new CreateAttendanceRequestRequest();
    r.setDate(HrDateUtils.format(day));
    r.setCheckIn(in);
    r.setCheckOut(out);
    r.setReason(AttendanceRequestReason.NO_INTERNET);
    return r;
  }

  private static AttendanceDay day(String shop, Employee e, LocalDate d) {
    return it.template.findOne(Query.query(Criteria.where("shopId").is(shop)
        .and("employeeId").is(e.getId()).and("date").is(HrDateUtils.format(d))),
        AttendanceDay.class);
  }

  private static List<HrNotification> notes(String shop) {
    return it.template.find(Query.query(Criteria.where("shopId").is(shop)), HrNotification.class);
  }

  @Test
  void askThenApproveWritesRequestPunchesAndARequestDayAndTellsBothSides() {
    String shop = "shop-ar-1";
    Employee e = worker(shop, "user-asha");
    LocalDate yesterday = today.minusDays(1);

    AttendanceRequestResponse asked = service.create("user-asha", ask(yesterday, "09:10", "18:30"));
    assertEquals(AttendanceRequestStatus.PENDING, asked.getStatus());
    // same-day hours: no morning cutoff (employee-shifts S6.3)
    assertNull(asked.getNextMorningBefore());
    HrNotification raised = notes(shop).get(0);
    assertEquals(HrNotificationType.ATTENDANCE_REQUESTED, raised.getType());
    assertEquals(asked.getId(), raised.getAttendanceRequestId());
    assertNull(raised.getRecipientUserId());

    DecideAttendanceRequestRequest fix = new DecideAttendanceRequestRequest();
    fix.setCheckIn("09:15");
    AttendanceRequestResponse done = service.approve(MANAGER, shop, asked.getId(), fix);

    assertEquals(AttendanceRequestStatus.APPROVED, done.getStatus());
    assertEquals("09:15", done.getApprovedCheckIn());
    assertEquals("18:30", done.getApprovedCheckOut());
    List<Punch> punches = it.punchDays.punchesOf(shop, e.getId(), HrDateUtils.format(yesterday));
    assertEquals(2, punches.size());
    assertTrue(punches.stream().allMatch(p -> p.getSource() == PunchSource.REQUEST));
    AttendanceDay marked = day(shop, e, yesterday);
    assertEquals(AttendanceSource.REQUEST, marked.getSource());
    assertEquals(AttendanceStatus.PRESENT, marked.getStatus());
    assertEquals("09:15", marked.getInTime());
    assertEquals("18:30", marked.getOutTime());
    assertTrue(notes(shop).stream().anyMatch(n -> n.getType()
        == HrNotificationType.ATTENDANCE_REQUEST_APPROVED
        && "user-asha".equals(n.getRecipientUserId())));

    // decided once: a second approve or a reject is refused and writes nothing
    BaseException again = assertThrows(BaseException.class,
        () -> service.approve(MANAGER, shop, asked.getId(), null));
    assertEquals(ErrorCode.HR_REQUEST_ALREADY_HANDLED, again.getErrorCode());
    assertEquals(2, it.punchDays.punchesOf(shop, e.getId(), HrDateUtils.format(yesterday)).size());
  }

  // employee-shifts S6.3, S6.5: a night worker's correction may end the next morning
  @Test
  void aNightRequestCarriesItsCutoffAndApprovesAnEarlierCheckOutAsTheNextMorning() {
    String shop = "shop-ar-night";
    Employee e = worker(shop, "user-nisha");
    e.setWorkStart("22:00");
    e.setWorkEnd("06:00");
    it.template.save(e);
    LocalDate yesterday = today.minusDays(1);

    AttendanceRequestResponse asked = service.create("user-nisha", ask(yesterday, "22:00", "06:00"));
    // 06:00 → next 22:00: the middle of the gap is 14:00
    assertEquals("14:00", asked.getNextMorningBefore());
    AttendanceRequestResponse listed = service.list(MANAGER, shop, "PENDING", 0, 20).getItems()
        .get(0);
    assertEquals(asked.getId(), listed.getId());
    assertEquals("14:00", listed.getNextMorningBefore());
    assertEquals("14:00", service.listOwn("user-nisha").get(0).getNextMorningBefore());

    // the manager corrects the check-out to 05:30, earlier than the 22:00 check-in
    DecideAttendanceRequestRequest fix = new DecideAttendanceRequestRequest();
    fix.setCheckOut("05:30");
    AttendanceRequestResponse done = service.approve(MANAGER, shop, asked.getId(), fix);

    assertEquals(AttendanceRequestStatus.APPROVED, done.getStatus());
    assertEquals("05:30", done.getApprovedCheckOut());
    assertEquals("14:00", done.getNextMorningBefore());
    List<Punch> punches = it.punchDays.punchesOf(shop, e.getId(), HrDateUtils.format(yesterday));
    assertEquals(2, punches.size());
    assertTrue(punches.stream().anyMatch(p -> p.getAt().equals(
        ZonedDateTime.of(today, java.time.LocalTime.of(5, 30), HrDateUtils.ZONE).toInstant())),
        "the check-out is on the next morning");
    AttendanceDay marked = day(shop, e, yesterday);
    assertEquals("22:00", marked.getInTime());
    assertEquals("05:30", marked.getOutTime());
  }

  @Test
  void aRequestWithSessionsBecomesAlternatingPunchesAndADayOfSessions() {
    String shop = "shop-ar-sessions";
    Employee e = worker(shop, "user-sana");
    LocalDate yesterday = today.minusDays(1);
    CreateAttendanceRequestRequest body = ask(yesterday, null, null);
    body.setSessions(List.of(new AttendanceSession("09:00", "13:00"),
        new AttendanceSession("13:45", "18:00")));

    AttendanceRequestResponse asked = service.create("user-sana", body);
    assertEquals("09:00", asked.getCheckIn());
    assertEquals("18:00", asked.getCheckOut());
    assertEquals(2, asked.getSessions().size());

    AttendanceRequestResponse done = service.approve(MANAGER, shop, asked.getId(), null);
    assertEquals(2, done.getApprovedSessions().size());
    // one punch per time, each with its own dedupe key (R:<id>:IN, R:<id>:OUT, R:<id>:IN:1 …)
    List<Punch> punches = it.punchDays.punchesOf(shop, e.getId(), HrDateUtils.format(yesterday));
    assertEquals(4, punches.size());
    assertEquals(4, punches.stream().map(Punch::getDedupeKey).distinct().count());
    AttendanceDay marked = day(shop, e, yesterday);
    assertEquals(AttendanceSource.REQUEST, marked.getSource());
    assertEquals(List.of(new AttendanceSession("09:00", "13:00"),
        new AttendanceSession("13:45", "18:00")), marked.getSessions());
    assertEquals(240 + 255, marked.getWorkedMinutes());
    assertEquals(4, marked.getPunchCount());
  }

  @Test
  void severalRequestsForTheSameDayAreAllowedAndRejectWritesNothing() {
    String shop = "shop-ar-2";
    Employee e = worker(shop, "user-bala");
    LocalDate d = today.minusDays(2);
    AttendanceRequestResponse first = service.create("user-bala", ask(d, "09:00", null));
    AttendanceRequestResponse second = service.create("user-bala", ask(d, null, "18:00"));

    DecideAttendanceRequestRequest note = new DecideAttendanceRequestRequest();
    note.setNote("You were on leave");
    AttendanceRequestResponse rejected = service.reject(MANAGER, shop, first.getId(), note);
    assertEquals(AttendanceRequestStatus.REJECTED, rejected.getStatus());
    assertEquals("You were on leave", rejected.getDecisionNote());
    assertTrue(it.punchDays.punchesOf(shop, e.getId(), HrDateUtils.format(d)).isEmpty());

    AttendanceRequestResponse withdrawn = service.withdraw("user-bala", second.getId());
    assertEquals(AttendanceRequestStatus.WITHDRAWN, withdrawn.getStatus());
    // both are for the same day and were made at the same (fixed) instant: order between them
    // is not defined
    assertEquals(java.util.Set.of(withdrawn.getId(), rejected.getId()),
        service.listOwn("user-bala").stream().map(AttendanceRequestResponse::getId)
            .collect(java.util.stream.Collectors.toSet()));
  }

  @Test
  void aHandMadeMarkALockedMonthAndTheDateWindowRefuse() {
    String shop = "shop-ar-3";
    Employee e = worker(shop, "user-chitra");
    LocalDate d = today.minusDays(3);
    AttendanceRequestResponse asked = service.create("user-chitra", ask(d, "09:00", "18:00"));
    AttendanceDay manual = new AttendanceDay();
    manual.setShopId(shop);
    manual.setEmployeeId(e.getId());
    manual.setDate(HrDateUtils.format(d));
    manual.setPeriod(HrDateUtils.periodOf(HrDateUtils.format(d)));
    manual.setStatus(AttendanceStatus.ABSENT);
    manual.setSource(AttendanceSource.MANUAL);
    it.template.insert(manual);

    BaseException byHand = assertThrows(BaseException.class,
        () -> service.approve(MANAGER, shop, asked.getId(), null));
    assertEquals(ErrorCode.HR_DAY_MARKED_BY_HAND, byHand.getErrorCode());
    assertEquals(AttendanceRequestStatus.PENDING,
        it.template.findById(asked.getId(), AttendanceRequest.class).getStatus());
    assertEquals(AttendanceStatus.ABSENT, day(shop, e, d).getStatus());

    assertThrows(ValidationException.class,
        () -> service.create("user-chitra", ask(today.minusDays(8), "09:00", null)));
    assertThrows(ValidationException.class,
        () -> service.create("user-chitra", ask(today.plusDays(1), "09:00", null)));
    // today: a time later than now (14:00) is refused, an earlier one is fine
    assertThrows(ValidationException.class,
        () -> service.create("user-chitra", ask(today, "15:00", null)));
    service.create("user-chitra", ask(today, "09:00", null));
    assertThrows(ValidationException.class,
        () -> service.create("user-chitra", ask(d, "18:00", "09:00")));

    PayrollRun run = new PayrollRun();
    run.setShopId(shop);
    run.setPeriod(PayCycle.periodOf(HrDateUtils.format(d), 1));
    run.setStatus(PayrollRunStatus.FINALISED);
    it.template.insert(run);
    BaseException locked = assertThrows(BaseException.class,
        () -> service.create("user-chitra", ask(d, "09:00", null)));
    assertEquals(ErrorCode.HR_PERIOD_LOCKED, locked.getErrorCode());
  }

  @Test
  void theManagerListShowsNamesAndTheWaitingCount() {
    String shop = "shop-ar-4";
    worker(shop, "user-dev");
    service.create("user-dev", ask(today.minusDays(1), "09:00", null));
    var page = service.list(MANAGER, shop, "PENDING", 0, 20);
    assertEquals(1, page.getTotalItems());
    assertEquals(1, page.getPending());
    assertEquals("Asha", page.getItems().get(0).getEmployeeName());
    assertThrows(ValidationException.class, () -> service.list(MANAGER, shop, "NOPE", 0, 20));
  }
}
