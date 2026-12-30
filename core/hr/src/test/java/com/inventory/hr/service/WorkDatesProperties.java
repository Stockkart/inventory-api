// Feature: employee-shifts, Property S6.8: with no overnight hours nothing changes
package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Employee shifts S6.8: for random shops (shop hours that may even end before they start, which
 * the settings never save), same-day shifts, employees with same-day own hours or none and any
 * shift history, and random times (in any order, also ones a validator would refuse):
 *
 * <ul>
 *   <li>every punch keeps its calendar date (S6.2 moves nothing);
 *   <li>the day's reading is SAME_DAY, the day is over at midnight and away stretches end there;
 *   <li>worked minutes, the break taken off, late from break, late and overtime equal the code
 *       before night shifts (copied below as it was);
 *   <li>"missing check-out" equals the rule before night shifts.
 * </ul>
 */
class WorkDatesProperties {

  private static final LocalDate DAY = LocalDate.of(2027, 1, 4);

  @Provide
  Arbitrary<String> time() {
    return Arbitraries.integers().between(0, 24 * 60 - 1)
        .map(m -> String.format("%02d:%02d", m / 60, m % 60));
  }

  /** A same-day pair "start-end" (start before end), or null. */
  @Provide
  Arbitrary<String[]> dayHours() {
    return Combinators.combine(Arbitraries.integers().between(0, 24 * 60 - 2),
        Arbitraries.integers().between(1, 16 * 60))
        .as((start, length) -> new String[] {hm(start), hm(Math.min(24 * 60 - 1,
            start + length))})
        .injectNull(0.3);
  }

  @Provide
  Arbitrary<HrSettings> shop() {
    Arbitrary<Integer> minutes = Arbitraries.integers().between(5, 180).injectNull(0.3);
    Arbitrary<Integer> small = Arbitraries.integers().between(0, 120).injectNull(0.3);
    return Combinators.combine(time(), time(), small, time().injectNull(0.3), minutes, small,
        dayHours(), Arbitraries.of(true, false))
        .as((start, end, grace, breakStart, breakMinutes, buffer, shift, overtime) -> {
          HrSettings s = HrSettingsService.withDefaults(null, "shop");
          s.setWorkStart(start);
          s.setWorkEnd(end);
          s.setGraceMinutes(grace);
          s.setBreakStart(breakStart);
          s.setBreakMinutes(breakMinutes);
          s.setBreakBufferMinutes(buffer);
          s.setOvertimeEnabled(overtime);
          if (shift != null) {
            s.setShifts(new ArrayList<>(List.of(new HrSettings.Shift("m", "Day", shift[0],
                shift[1], null, null, null, grace))));
          }
          return s;
        });
  }

  @Provide
  Arbitrary<Employee> employee() {
    Arbitrary<Integer> history = Arbitraries.integers().between(0, 3);
    return Combinators.combine(dayHours(), time().injectNull(0.5),
        Arbitraries.integers().between(5, 180).injectNull(0.5), history)
        .as((own, breakStart, breakMinutes, h) -> {
          Employee e = new Employee();
          e.setJoinDate("2025-01-01");
          if (own != null) {
            e.setWorkStart(own[0]);
            e.setWorkEnd(own[1]);
          }
          e.setBreakStart(breakStart);
          e.setBreakMinutes(breakMinutes);
          List<Employee.ShiftChange> changes = new ArrayList<>();
          if (h >= 1) {
            changes.add(new Employee.ShiftChange("2026-12-01", "m", Instant.EPOCH, "u"));
          }
          if (h >= 2) {
            changes.add(new Employee.ShiftChange("2027-01-05", null, Instant.EPOCH, "u"));
          }
          if (h == 3) {
            changes.add(new Employee.ShiftChange("2027-01-03", "deleted", Instant.EPOCH, "u"));
          }
          e.setShiftChanges(changes.isEmpty() ? null : changes);
          return e;
        });
  }

  /** 1–6 sessions of any times, in any order; the last may be open. */
  @Provide
  Arbitrary<List<AttendanceSession>> sessions() {
    Arbitrary<AttendanceSession> session = Combinators.combine(time(), time().injectNull(0.2))
        .as(AttendanceSession::new);
    return session.list().ofMinSize(1).ofMaxSize(6);
  }

  @Property
  void withNoOvernightHoursNothingMoves(@ForAll("shop") HrSettings shop,
      @ForAll("employee") Employee e, @ForAll("sessions") List<AttendanceSession> sessions,
      @ForAll("time") String punchTime) {
    // work dates: a punch on any of three days keeps its calendar date
    for (LocalDate d : List.of(DAY.minusDays(1), DAY, DAY.plusDays(1))) {
      Instant at = d.atTime(HrDateUtils.parseTime(punchTime)).atZone(HrDateUtils.ZONE)
          .toInstant();
      assertEquals(d, WorkDates.workDate(at, shop, e));
    }
    WorkHours.DayHours hours = WorkHours.forDay(shop, e, DAY);
    WorkDates.Reading reading = WorkDates.reading(shop, e, DAY);
    assertFalse(reading.overnight());
    assertFalse(PresenceEventService.rule(shop, e, DAY).overnight());
    assertEquals(DAY.plusDays(1).atStartOfDay(HrDateUtils.ZONE).toInstant(),
        AwayStretches.dayEnd(DAY, PresenceEventService.rule(shop, e, DAY)));

    // sessions and the break, as DaySessions worked them out before night shifts
    DaySessions.BreakRule rule = DaySessions.BreakRule.of(hours);
    Old old = oldWorked(sessions, hours.breakStart(), hours.breakMinutes(),
        hours.breakBufferMinutes());
    DaySessions.Worked now = DaySessions.worked(sessions, rule, reading);
    assertEquals(old.worked(), now.workedMinutes());
    assertEquals(old.deducted(), now.breakDeductedMinutes());
    assertEquals(old.lateFromBreak(), now.lateFromBreak());

    // late and overtime, as DayStatusResolver worked them out before night shifts
    AttendanceDay mark = new AttendanceDay();
    mark.setStatus(AttendanceStatus.PRESENT);
    mark.setSessions(sessions);
    mark.setInTime(sessions.get(0).getIn());
    DayStatusResolver.Resolution r = DayStatusResolver.resolve(DAY, e, mark, null, false, shop);
    LocalTime start = hours.start();
    LocalTime end = hours.end();
    LocalTime in = HrDateUtils.parseTime(mark.getInTime());
    boolean oldLate = in != null && start != null
        && in.isAfter(start.plusMinutes(hours.graceMinutes()))
        && !start.plusMinutes(hours.graceMinutes()).isBefore(start);
    int oldOvertime = 0;
    if (Boolean.TRUE.equals(shop.getOvertimeEnabled()) && old.worked() != null && start != null
        && end != null && end.isAfter(start)) {
      oldOvertime = Math.max(0, old.worked() - (int) Duration.between(start, end).toMinutes());
    }
    if (r.status() == com.inventory.hr.domain.model.enums.DayStatus.PRESENT
        || r.status() == com.inventory.hr.domain.model.enums.DayStatus.HALF_DAY) {
      assertEquals(oldLate, r.late());
      assertEquals(old.worked(), r.workedMinutes());
      assertEquals(oldOvertime, r.overtimeMinutes());
    }

    // "missing check-out" with one open session, before night shifts
    for (LocalTime t : List.of(LocalTime.MIN, LocalTime.NOON, LocalTime.of(23, 59))) {
      for (LocalDate today : List.of(DAY, DAY.plusDays(1))) {
        boolean before = DAY.isBefore(today)
            || (DAY.equals(today) && end != null && !t.isBefore(end));
        assertEquals(before, PunchDayDeriver.isMissingCheckOut(1, DAY, today, t, end,
            reading.overnight()));
      }
    }
  }

  private record Old(Integer worked, int deducted, boolean lateFromBreak) {}

  /** DaySessions.worked before night shifts, as it was. */
  private static Old oldWorked(List<AttendanceSession> sessions, LocalTime breakStart,
      Integer breakMinutes, Integer breakBuffer) {
    Integer total = null;
    for (AttendanceSession s : sessions) {
      Integer m = oldMinutes(s);
      if (m != null) {
        total = (total == null ? 0 : total) + m;
      }
    }
    if (total == null) {
      return new Old(null, 0, false);
    }
    if (breakStart == null || breakMinutes == null || breakMinutes <= 0) {
      return new Old(total, 0, false);
    }
    int b = breakBuffer != null && breakBuffer > 0 ? breakBuffer : 0;
    if (breakStart.getHour() * 60 + breakStart.getMinute() + breakMinutes + b >= 24 * 60) {
      return new Old(total, 0, false);
    }
    LocalTime bs = breakStart;
    LocalTime be = breakStart.plusMinutes(breakMinutes);
    boolean tookBreak = false;
    boolean lateFromBreak = false;
    for (int i = 0; i + 1 < sessions.size(); i++) {
      LocalTime out = HrDateUtils.parseTime(sessions.get(i).getOut());
      LocalTime nextIn = HrDateUtils.parseTime(sessions.get(i + 1).getIn());
      if (out == null || nextIn == null) {
        continue;
      }
      if (out.isBefore(be) && nextIn.isAfter(bs)) {
        tookBreak = true;
      }
      if (!out.isBefore(bs) && !out.isAfter(be) && nextIn.isAfter(be.plusMinutes(b))) {
        lateFromBreak = true;
      }
    }
    int deducted = 0;
    if (!tookBreak) {
      for (AttendanceSession s : sessions) {
        if (oldMinutes(s) == null) {
          continue;
        }
        LocalTime in = HrDateUtils.parseTime(s.getIn());
        LocalTime out = HrDateUtils.parseTime(s.getOut());
        LocalTime from = in.isAfter(bs) ? in : bs;
        LocalTime to = out.isBefore(be) ? out : be;
        if (to.isAfter(from)) {
          deducted += (int) Duration.between(from, to).toMinutes();
        }
      }
      deducted = Math.min(deducted, Math.min(breakMinutes, total));
    }
    return new Old(total - deducted, deducted, lateFromBreak);
  }

  private static Integer oldMinutes(AttendanceSession s) {
    LocalTime in = HrDateUtils.parseTime(s.getIn());
    LocalTime out = HrDateUtils.parseTime(s.getOut());
    if (in == null || out == null || !out.isAfter(in)) {
      return null;
    }
    return (int) Duration.between(in, out).toMinutes();
  }

  private static String hm(int minute) {
    return String.format("%02d:%02d", minute / 60, minute % 60);
  }
}
