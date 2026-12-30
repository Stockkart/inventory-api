package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Worked minutes from sessions and the break rule (team-app-fixes R13.3–R13.4, R14.2–R14.3). */
class DaySessionsTest {

  /** 13:00, 45 minutes, buffer 10: the window is 13:00–13:45, "late" after 13:55. */
  private static final DaySessions.BreakRule LUNCH =
      DaySessions.BreakRule.of(LocalTime.of(13, 0), 45, 10);

  private static List<AttendanceSession> sessions(String... times) {
    List<AttendanceSession> list = new java.util.ArrayList<>();
    for (int i = 0; i < times.length; i += 2) {
      list.add(new AttendanceSession(times[i], i + 1 < times.length ? times[i + 1] : null));
    }
    return list;
  }

  @Test
  void workedIsTheSumOfCompleteSessions() {
    DaySessions.Worked w = DaySessions.worked(sessions("09:00", "13:00", "13:45", "18:00"), null);

    assertEquals(495, w.workedMinutes());
    assertEquals(0, w.breakDeductedMinutes());
    assertFalse(w.lateFromBreak());
  }

  @Test
  void anOpenLastSessionAddsNothingAndNoCompleteSessionIsNull() {
    assertEquals(240, DaySessions.worked(sessions("09:00", "13:00", "14:00"), null)
        .workedMinutes());
    assertNull(DaySessions.worked(sessions("09:00"), null).workedMinutes());
    assertNull(DaySessions.worked(List.of(), LUNCH).workedMinutes());
  }

  @Test
  void aDayWithoutABreakPunchLosesTheBreakLength() {
    DaySessions.Worked w = DaySessions.worked(sessions("09:00", "18:00"), LUNCH);

    assertEquals(540 - 45, w.workedMinutes());
    assertEquals(45, w.breakDeductedMinutes());
  }

  @Test
  void aCheckOutForTheBreakKeepsEveryWorkedMinute() {
    DaySessions.Worked w = DaySessions.worked(sessions("09:00", "13:05", "13:40", "18:00"),
        LUNCH);

    assertEquals(245 + 260, w.workedMinutes());
    assertEquals(0, w.breakDeductedMinutes());
    assertFalse(w.lateFromBreak());
  }

  @Test
  void aGapThatOnlyTouchesTheWindowStillCountsAsTheBreak() {
    // out 12:30, back 13:10: the gap overlaps 13:00–13:45
    DaySessions.Worked w = DaySessions.worked(sessions("09:00", "12:30", "13:10", "18:00"),
        LUNCH);

    assertEquals(0, w.breakDeductedMinutes());
  }

  @Test
  void aDayThatEndsBeforeTheBreakLosesNothingAndOneThatEndsInsideItLosesThePart() {
    assertEquals(0, DaySessions.worked(sessions("08:00", "12:00"), LUNCH)
        .breakDeductedMinutes());
    assertEquals(20, DaySessions.worked(sessions("08:00", "13:20"), LUNCH)
        .breakDeductedMinutes());
    assertEquals(0, DaySessions.worked(sessions("14:00", "20:00"), LUNCH)
        .breakDeductedMinutes());
  }

  @Test
  void theDeductionNeverGoesBelowZero() {
    DaySessions.BreakRule long180 = DaySessions.BreakRule.of(LocalTime.of(13, 0), 180, 0);

    DaySessions.Worked w = DaySessions.worked(sessions("13:10", "13:40"), long180);

    assertEquals(0, w.workedMinutes());
    assertEquals(30, w.breakDeductedMinutes());
  }

  @Test
  void backAfterBreakEndPlusBufferIsLateFromBreak() {
    // out 13:05 (inside the window), back 14:00 (after 13:45 + 10)
    assertTrue(DaySessions.worked(sessions("09:00", "13:05", "14:00", "18:00"), LUNCH)
        .lateFromBreak());
    // back 13:55 exactly: inside the buffer
    assertFalse(DaySessions.worked(sessions("09:00", "13:05", "13:55", "18:00"), LUNCH)
        .lateFromBreak());
    // out before the window: an errand, not the break
    assertFalse(DaySessions.worked(sessions("09:00", "12:00", "15:00", "18:00"), LUNCH)
        .lateFromBreak());
    // out inside the window and never back: no return to be late from
    assertFalse(DaySessions.worked(sessions("09:00", "13:10"), LUNCH).lateFromBreak());
  }

  @Test
  void aDayStoredBeforeSessionsIsOneSession() {
    AttendanceDay old = new AttendanceDay();
    old.setInTime("09:00");
    old.setOutTime("18:00");

    assertEquals(List.of(new AttendanceSession("09:00", "18:00")), DaySessions.of(old));

    old.setOutTime(null);
    assertEquals(List.of(new AttendanceSession("09:00", null)), DaySessions.of(old));
    old.setInTime(null);
    old.setOutTime("18:00");
    assertTrue(DaySessions.of(old).isEmpty(), "an out-time alone is no session, as before");
  }

  @Test
  void storedSessionsWinOverTheInOutPair() {
    AttendanceDay day = new AttendanceDay();
    day.setInTime("09:00");
    day.setOutTime("18:00");
    day.setSessions(sessions("09:00", "13:00", "14:00", "18:00"));

    assertEquals(2, DaySessions.of(day).size());
  }

  @Test
  void theEmployeesBreakFieldsOverrideTheShopsOneByOne() {
    HrSettings shop = new HrSettings();
    shop.setBreakStart("13:00");
    shop.setBreakMinutes(45);
    shop.setBreakBufferMinutes(10);
    Employee e = new Employee();
    e.setBreakStart("14:00");

    DaySessions.BreakRule rule =
        DaySessions.BreakRule.of(e, shop, java.time.LocalDate.of(2026, 1, 5));

    assertEquals(LocalTime.of(14, 0), rule.start());
    assertEquals(45, rule.minutes());
    assertEquals(10, rule.bufferMinutes());
    assertNull(DaySessions.BreakRule.of(new Employee(), new HrSettings(),
        java.time.LocalDate.of(2026, 1, 5)), "empty = no break");
    assertNull(DaySessions.BreakRule.of(LocalTime.of(23, 30), 45, 0), "past midnight");
  }
}
