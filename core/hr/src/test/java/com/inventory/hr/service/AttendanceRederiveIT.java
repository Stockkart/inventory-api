package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrAuditEvent;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayrollRun;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.domain.model.enums.HrAuditAction;
import com.inventory.hr.domain.model.enums.PayrollRunStatus;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.rest.dto.response.RederiveAttendanceResponse;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

/**
 * {@code POST /hr/attendance/rederive} against a real MongoDB (team-app-fixes R16.2): days
 * derived by the old rule (in = first, out = last punch, every later punch stored as OUT) come back
 * as sessions with the summed hours; hand-made marks and cleared days stay as they are; a
 * finalised month is refused and nothing changes. Runs only with {@code
 * -Dstockkart.test.mongo.uri=…}.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class AttendanceRederiveIT {

  private static final String MANAGER = "manager-1";
  /** A month well in the past (closed; the IT caller may run payroll). */
  private static final YearMonth MONTH = YearMonth.of(2025, 4);
  private static final LocalDate TUE = LocalDate.of(2025, 4, 8);
  private static final LocalDate WED = LocalDate.of(2025, 4, 9);
  private static final LocalDate THU = LocalDate.of(2025, 4, 10);
  private static HrMongoItSupport it;

  @BeforeAll
  static void setUp() {
    it = new HrMongoItSupport("rederive_it");
  }

  @AfterAll
  static void tearDown() {
    it.close();
  }

  private static Punch punch(String shop, Employee e, LocalDate d, String hhmm, int n,
      PunchDirection stored) {
    Punch p = new Punch();
    p.setShopId(shop);
    p.setEmployeeId(e.getId());
    p.setAt(d.atTime(LocalTime.parse(hhmm)).atZone(HrDateUtils.ZONE).toInstant());
    p.setLocalDate(HrDateUtils.format(d));
    p.setSource(PunchSource.BIOMETRIC_APP);
    p.setDirection(stored);
    p.setDedupeKey("B:" + e.getId() + ":" + d + ":" + n);
    p.setCreatedAt(Instant.now());
    return it.template.insert(p);
  }

  /** The four punches of a lunch-break day, stored the old way (IN, then OUT, OUT, OUT). */
  private static void lunchDay(String shop, Employee e, LocalDate d) {
    punch(shop, e, d, "09:00", 1, PunchDirection.IN);
    punch(shop, e, d, "13:00", 2, PunchDirection.OUT);
    punch(shop, e, d, "13:45", 3, PunchDirection.OUT);
    punch(shop, e, d, "18:00", 4, PunchDirection.OUT);
  }

  /** The day as the old deriver stored it: first to last, no sessions. */
  private static AttendanceDay oldDerived(String shop, Employee e, LocalDate d) {
    AttendanceDay day = new AttendanceDay();
    day.setShopId(shop);
    day.setEmployeeId(e.getId());
    day.setDate(HrDateUtils.format(d));
    day.setPeriod(HrDateUtils.periodOf(day.getDate()));
    day.setStatus(AttendanceStatus.PRESENT);
    day.setInTime("09:00");
    day.setOutTime("18:00");
    day.setWorkedMinutes(540);
    day.setSource(AttendanceSource.BIOMETRIC_APP);
    day.setPunchCount(4);
    day.setMissingCheckOut(false);
    day.setMarkedAt(Instant.now());
    return it.template.insert(day);
  }

  private static AttendanceDay stored(String shop, Employee e, LocalDate d) {
    return it.template.findOne(Query.query(Criteria.where("shopId").is(shop)
        .and("employeeId").is(e.getId()).and("date").is(HrDateUtils.format(d))),
        AttendanceDay.class);
  }

  @Test
  void oldDaysComeBackAsSessionsAndHandMarksAndClearedDaysStay() {
    String shop = "shop-rederive-1";
    Employee e = it.employee(shop, "EMP-001", "Asha", null);
    HrSettings settings = it.settings.effectiveSettings(shop);
    lunchDay(shop, e, TUE);
    oldDerived(shop, e, TUE);
    // a hand-made mark over punches
    lunchDay(shop, e, WED);
    AttendanceDay manual = new AttendanceDay();
    manual.setShopId(shop);
    manual.setEmployeeId(e.getId());
    manual.setDate(HrDateUtils.format(WED));
    manual.setStatus(AttendanceStatus.ABSENT);
    manual.setSource(AttendanceSource.MANUAL);
    manual.setMarkedByUserId(MANAGER);
    it.template.insert(manual);
    // punches whose day a manager cleared: no stored row
    lunchDay(shop, e, THU);

    // before: the old day reads as one session, breaks counted as work
    assertEquals(540, DayStatusResolver.resolve(TUE, e, stored(shop, e, TUE), null, false,
        settings).workedMinutes());

    RederiveAttendanceResponse r = it.attendance.rederive(MANAGER, shop, MONTH.toString());

    assertEquals("2025-04-01", r.getFrom());
    assertEquals("2025-04-30", r.getTo());
    assertEquals(1, r.getUpdated());
    assertEquals(0, r.getUnchanged());
    assertEquals(1, r.getHandMarked());
    assertEquals(0, r.getSkipped());
    AttendanceDay tue = stored(shop, e, TUE);
    assertEquals(List.of(new AttendanceSession("09:00", "13:00"),
        new AttendanceSession("13:45", "18:00")), tue.getSessions());
    assertEquals("09:00", tue.getInTime());
    assertEquals("18:00", tue.getOutTime());
    assertEquals(240 + 255, tue.getWorkedMinutes());
    assertEquals(4, tue.getPunchCount(), "the punch count never goes down");
    assertEquals(495, DayStatusResolver.resolve(TUE, e, tue, null, false, settings)
        .workedMinutes());
    AttendanceDay wed = stored(shop, e, WED);
    assertEquals(AttendanceStatus.ABSENT, wed.getStatus());
    assertNull(wed.getSessions());
    assertNull(stored(shop, e, THU), "a cleared day is not created again");

    // a second run finds nothing left to change
    RederiveAttendanceResponse again = it.attendance.rederive(MANAGER, shop, MONTH.toString());
    assertEquals(0, again.getUpdated());
    assertEquals(1, again.getUnchanged());

    List<HrAuditEvent> audit = it.template.find(Query.query(Criteria.where("shopId").is(shop)
        .and("action").is(HrAuditAction.ATTENDANCE_REDERIVED)), HrAuditEvent.class);
    assertEquals(2, audit.size());
    assertEquals(MONTH.toString(), audit.get(0).getPeriod());
  }

  @Test
  void aFinalisedMonthIsRefusedAndNothingChanges() {
    String shop = "shop-rederive-2";
    Employee e = it.employee(shop, "EMP-001", "Bala", null);
    lunchDay(shop, e, TUE);
    oldDerived(shop, e, TUE);
    PayrollRun run = new PayrollRun();
    run.setShopId(shop);
    run.setPeriod(MONTH.toString());
    run.setStatus(PayrollRunStatus.FINALISED);
    it.template.insert(run);

    BaseException refused = assertThrows(BaseException.class,
        () -> it.attendance.rederive(MANAGER, shop, MONTH.toString()));

    assertEquals(ErrorCode.HR_PERIOD_LOCKED, refused.getErrorCode());
    AttendanceDay tue = stored(shop, e, TUE);
    assertNull(tue.getSessions());
    assertEquals(540, tue.getWorkedMinutes());
  }
}
