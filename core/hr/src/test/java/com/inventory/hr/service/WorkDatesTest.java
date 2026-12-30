package com.inventory.hr.service;

import static com.inventory.hr.HrTestFixtures.SHOP;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Night shifts (employee-shifts S6): work dates, reading times across midnight, day ends. */
class WorkDatesTest {

  private static final LocalDate D = LocalDate.of(2026, 12, 30);

  private static HrSettings shop() {
    HrSettings s = HrSettingsService.withDefaults(null, SHOP);
    s.setShifts(new ArrayList<>(List.of(
        new HrSettings.Shift("n", "Night", "22:00", "06:00", null, null, null, 10),
        new HrSettings.Shift("d", "Day", "09:00", "17:00", null, null, null, null))));
    return s;
  }

  /** On the night shift from {@code from}; on the day shift from {@code dayFrom} when set. */
  private static Employee nightFrom(String from, String dayFrom) {
    Employee e = new Employee();
    e.setId("e1");
    e.setJoinDate("2025-01-01");
    List<Employee.ShiftChange> changes = new ArrayList<>();
    changes.add(new Employee.ShiftChange(from, "n", Instant.EPOCH, "u"));
    if (dayFrom != null) {
      changes.add(new Employee.ShiftChange(dayFrom, "d", Instant.EPOCH, "u"));
    }
    e.setShiftChanges(changes);
    return e;
  }

  private static Instant at(LocalDate date, int h, int m) {
    return date.atTime(h, m).atZone(HrDateUtils.ZONE).toInstant();
  }

  @Test
  void aPunchBeforeTheMiddleOfTheGapGoesToThePreviousDate() {
    Employee e = nightFrom("2026-12-01", null);
    HrSettings s = shop();
    assertEquals(D, WorkDates.workDate(at(D, 22, 5), s, e));
    assertEquals(D, WorkDates.workDate(at(D.plusDays(1), 0, 30), s, e));
    assertEquals(D, WorkDates.workDate(at(D.plusDays(1), 6, 10), s, e));
    // 22:00–06:00: the gap is 06:00–22:00, its middle 14:00
    assertEquals(D, WorkDates.workDate(at(D.plusDays(1), 13, 59), s, e));
    assertEquals(D.plusDays(1), WorkDates.workDate(at(D.plusDays(1), 14, 0), s, e));
  }

  @Test
  void theMorningAfterTheLastNightAPunchForTheDayShiftStaysOnItsDate() {
    // night until the 30th, day shift 09:00 from the 31st: the gap 06:00–09:00, middle 07:30
    Employee e = nightFrom("2026-12-01", "2026-12-31");
    HrSettings s = shop();
    assertEquals(D, WorkDates.workDate(at(D.plusDays(1), 6, 10), s, e));
    assertEquals(D.plusDays(1), WorkDates.workDate(at(D.plusDays(1), 8, 55), s, e));
    assertEquals(LocalTime.of(7, 30), WorkDates.reading(s, e, D).nextMorningBefore());
  }

  @Test
  void shopHoursAndDayShiftsNeverMoveAPunch() {
    HrSettings s = shop();
    Employee none = new Employee();
    assertEquals(D, WorkDates.workDate(at(D, 0, 30), s, none));
    Employee day = new Employee();
    day.setShiftChanges(new ArrayList<>(List.of(
        new Employee.ShiftChange("2026-12-01", "d", Instant.EPOCH, "u"))));
    assertEquals(D, WorkDates.workDate(at(D, 0, 30), s, day));
    assertFalse(WorkDates.mayCrossMidnight(none));
    // shop hours that end before they start are not night hours (S6.9)
    s.setWorkStart("22:00");
    s.setWorkEnd("06:00");
    assertFalse(WorkDates.reading(s, none, D).overnight());
    assertNull(WorkDates.lengthMinutes(WorkHours.forDay(s, none, D)));
  }

  @Test
  void ownNightHoursCrossMidnightToo() {
    Employee e = new Employee();
    e.setWorkStart("21:00");
    e.setWorkEnd("05:00");
    assertTrue(WorkDates.mayCrossMidnight(e));
    assertEquals(D, WorkDates.workDate(at(D.plusDays(1), 5, 30), shop(), e));
    assertEquals(480, WorkDates.lengthMinutes(WorkHours.forDay(shop(), e, D)));
    assertEquals(LocalTime.of(13, 0), WorkDates.reading(shop(), e, D).nextMorningBefore());
  }

  @Test
  void timesAreReadAcrossMidnightOnANightDay() {
    WorkDates.Reading r = WorkDates.reading(shop(), nightFrom("2026-12-01", null), D);
    assertArrayEquals(new Integer[] {1325, 1810},
        r.minutes(Arrays.asList("22:05", "06:10")));
    // a first time before 14:00 is already the next morning: 00:30 is 24 h 30 min in
    assertArrayEquals(new Integer[] {1470, 1800}, r.minutes(Arrays.asList("00:30", "06:00")));
    // earlier than the one before: the next morning, even after 14:00
    assertArrayEquals(new Integer[] {1380, 2340}, r.minutes(Arrays.asList("23:00", "15:00")));
    assertArrayEquals(new Integer[] {1325, null, 1810},
        r.minutes(Arrays.asList("22:05", null, "06:10")));
    assertArrayEquals(new boolean[] {false, true}, r.nextMorning(List.of("22:05", "06:10")));
    // a same-day reading never moves a time
    assertArrayEquals(new Integer[] {1325, 370},
        WorkDates.Reading.SAME_DAY.minutes(Arrays.asList("22:05", "06:10")));
  }

  @Test
  void aNightDayIsOverAtTheShiftsEndOnTheNextMorning() {
    HrSettings s = shop();
    Employee e = nightFrom("2026-12-01", null);
    assertEquals(at(D.plusDays(1), 6, 0), WorkDates.dayOver(D, WorkHours.forDay(s, e, D)));
    assertEquals(at(D, 21, 0), WorkDates.dayOver(D, WorkHours.forDay(s, new Employee(), D)));
    assertEquals(at(D.plusDays(1), 2, 0), WorkDates.instantOf(D, 26 * 60));
  }

  @Test
  void theDayOfANightShiftIsWorkedAcrossMidnight() {
    HrSettings s = shop();
    s.setOvertimeEnabled(true);
    Employee e = nightFrom("2026-12-01", null);
    AttendanceDay day = new AttendanceDay();
    day.setStatus(AttendanceStatus.PRESENT);
    day.setInTime("22:05");
    day.setOutTime("06:10");
    DayStatusResolver.Resolution r = DayStatusResolver.resolve(D, e, day, null, false, s);
    assertEquals(485, r.workedMinutes());
    assertFalse(r.late());
    assertEquals(5, r.overtimeMinutes());

    day.setInTime("22:11");
    assertTrue(DayStatusResolver.resolve(D, e, day, null, false, s).late(), "after 22:00 + 10");
    day.setInTime("00:30");
    DayStatusResolver.Resolution late = DayStatusResolver.resolve(D, e, day, null, false, s);
    assertTrue(late.late(), "00:30 is after midnight, so after 22:10");
    assertEquals(340, late.workedMinutes());
  }

  @Test
  void aBreakAcrossMidnightIsTakenOffAndLateFromItCounts() {
    HrSettings s = shop();
    s.getShifts().get(0).setBreakStart("23:45");
    s.getShifts().get(0).setBreakMinutes(30);
    s.getShifts().get(0).setBreakBufferMinutes(5);
    Employee e = nightFrom("2026-12-01", null);
    WorkHours.DayHours hours = WorkHours.forDay(s, e, D);
    DaySessions.BreakRule rule = DaySessions.BreakRule.of(hours);
    assertEquals(1425, rule.startMinute());
    WorkDates.Reading r = WorkDates.reading(s, e, D);
    // no break taken: the 30 minutes 23:45–00:15 are taken off
    DaySessions.Worked through = DaySessions.worked(
        List.of(new AttendanceSession("22:00", "06:00")), rule, r);
    assertEquals(450, through.workedMinutes());
    assertEquals(30, through.breakDeductedMinutes());
    // out at 23:50, back at 00:40: a break was taken, late from it (after 00:15 + 5)
    DaySessions.Worked back = DaySessions.worked(List.of(new AttendanceSession("22:00",
        "23:50"), new AttendanceSession("00:40", "06:00")), rule, r);
    assertEquals(110 + 320, back.workedMinutes());
    assertEquals(0, back.breakDeductedMinutes());
    assertTrue(back.lateFromBreak());
    // a break at 02:00 is on the next morning
    s.getShifts().get(0).setBreakStart("02:00");
    assertEquals(26 * 60, DaySessions.BreakRule.of(WorkHours.forDay(s, e, D)).startMinute());
  }

  @Test
  void aNightDaysCheckOutIsMissingOnlyAfterTheRealEnd() {
    LocalDate next = D.plusDays(1);
    LocalTime end = LocalTime.of(6, 0);
    assertFalse(PunchDayDeriver.isMissingCheckOut(1, D, next, LocalTime.of(2, 0), end, true));
    assertFalse(PunchDayDeriver.isMissingCheckOut(1, D, next, LocalTime.of(5, 59), end, true));
    assertTrue(PunchDayDeriver.isMissingCheckOut(1, D, next, LocalTime.of(6, 0), end, true));
    assertTrue(PunchDayDeriver.isMissingCheckOut(1, D, next.plusDays(1), LocalTime.MIN, end,
        true));
    assertFalse(PunchDayDeriver.isMissingCheckOut(1, D, D, LocalTime.of(23, 0), end, true));
    // the same day without night hours: over at midnight as before
    assertTrue(PunchDayDeriver.isMissingCheckOut(1, D, next, LocalTime.of(2, 0), end, false));
  }

  @Test
  void anAwayStretchOfANightDayRunsToTheShiftsEnd() {
    AwayStretches.Rule rule = new AwayStretches.Rule(15, true, LocalTime.of(22, 0),
        LocalTime.of(6, 0), true);
    assertEquals(at(D.plusDays(1), 6, 0), AwayStretches.dayEnd(D, rule));
    List<AwayStretches.Session> sessions = List.of(
        new AwayStretches.Session(at(D, 22, 5), null));
    List<AwayStretches.Event> events = List.of(new AwayStretches.Event("l1",
        com.inventory.hr.domain.model.enums.PresenceEventKind.LEFT, at(D.plusDays(1), 2, 0)));
    List<AwayStretches.Stretch> counting = AwayStretches.counting(events, sessions, D,
        at(D.plusDays(1), 9, 0), rule);
    assertEquals(1, counting.size());
    assertEquals(AwayStretches.End.DAY_END, counting.get(0).endedBy());
    assertEquals(at(D.plusDays(1), 6, 0), counting.get(0).end());
    // read back from the stored day's HH:mm sessions, the 06:10 check-out is the next morning
    List<AwayStretches.Session> stored = AwayStretches.sessionsOfDay(
        List.of(new AttendanceSession("22:05", "06:10")), D,
        new WorkDates.Reading(LocalTime.of(14, 0)));
    assertEquals(at(D.plusDays(1), 6, 10).plusSeconds(59), stored.get(0).out());
  }
}
