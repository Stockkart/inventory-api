// Feature: employee-shifts, Property S3.2: with no shifts the hours are exactly the old ones
package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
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
 * Employee shifts S3.2: for random shop settings and employees with no shift (no shifts, shifts
 * nobody is on, or a history that only says "Shop hours" or names a deleted shift), {@link
 * WorkHours} gives exactly what the inline code of every reader gave before shifts: day status
 * (start, end, grace), sessions (the break), payroll (working minutes), Away alerts (own hours as
 * a pair) and the automatic check-out (work end). Own hours are generated as the form saves them:
 * both or neither.
 */
class WorkHoursProperties {

  private static final LocalDate DAY = LocalDate.of(2027, 1, 4);

  @Provide
  Arbitrary<String> time() {
    return Arbitraries.integers().between(0, 24 * 60 - 1)
        .map(m -> String.format("%02d:%02d", m / 60, m % 60)).injectNull(0.3);
  }

  @Provide
  Arbitrary<HrSettings> shop() {
    Arbitrary<Integer> minutes = Arbitraries.integers().between(5, 180).injectNull(0.3);
    Arbitrary<Integer> small = Arbitraries.integers().between(0, 120).injectNull(0.3);
    Arbitrary<Integer> shiftsKind = Arbitraries.integers().between(0, 1);
    return Combinators.combine(time(), time(), small, time(), minutes, small, shiftsKind)
        .as((start, end, grace, breakStart, breakMinutes, buffer, kind) -> {
          HrSettings s = new HrSettings();
          s.setWorkStart(start);
          s.setWorkEnd(end);
          s.setGraceMinutes(grace);
          s.setBreakStart(breakStart);
          s.setBreakMinutes(breakMinutes);
          s.setBreakBufferMinutes(buffer);
          if (kind == 1) {
            // a shift exists, but nobody is on it
            s.setShifts(new ArrayList<>(List.of(new HrSettings.Shift("m", "Morning", "07:00",
                "15:00", "11:00", 20, 3, 1))));
          }
          return s;
        });
  }

  @Provide
  Arbitrary<Employee> employee() {
    Arbitrary<Integer> minutes = Arbitraries.integers().between(5, 180).injectNull(0.5);
    Arbitrary<Integer> buffer = Arbitraries.integers().between(0, 60).injectNull(0.5);
    Arbitrary<Boolean> own = Arbitraries.of(true, false);
    Arbitrary<Integer> history = Arbitraries.integers().between(0, 3);
    return Combinators.combine(own, time(), time(), time(), minutes, buffer, history)
        .as((hasOwn, start, end, breakStart, breakMinutes, breakBuffer, h) -> {
          Employee e = new Employee();
          // own hours as the form saved them before night shifts (S6.8): start before end
          if (hasOwn && start != null && end != null && start.compareTo(end) < 0) {
            e.setWorkStart(start);
            e.setWorkEnd(end);
          }
          e.setBreakStart(breakStart);
          e.setBreakMinutes(breakMinutes);
          e.setBreakBufferMinutes(breakBuffer);
          List<Employee.ShiftChange> changes = new ArrayList<>();
          if (h == 1) {
            changes.add(new Employee.ShiftChange("2026-12-01", null, Instant.EPOCH, "u"));
          } else if (h == 2) {
            changes.add(new Employee.ShiftChange("2026-12-01", "deleted", Instant.EPOCH, "u"));
          } else if (h == 3) {
            // a shift only from a later date: not yet on the day
            changes.add(new Employee.ShiftChange("2027-02-01", "m", Instant.EPOCH, "u"));
          }
          e.setShiftChanges(changes);
          return e;
        });
  }

  @Property
  void withNoShiftEveryReaderGetsTheOldHours(@ForAll("shop") HrSettings shop,
      @ForAll("employee") Employee e) {
    WorkHours.DayHours h = WorkHours.forDay(shop, e, DAY);

    // DayStatusResolver before shifts: each of start and end own, else the shop's; grace shop
    LocalTime oldStart = HrDateUtils.parseTime(e.getWorkStart() != null ? e.getWorkStart()
        : shop.getWorkStart());
    LocalTime oldEnd = HrDateUtils.parseTime(e.getWorkEnd() != null ? e.getWorkEnd()
        : shop.getWorkEnd());
    int oldGrace = shop.getGraceMinutes() != null ? shop.getGraceMinutes() : 0;
    assertEquals(oldStart, h.start());
    assertEquals(oldEnd, h.end());
    assertEquals(oldGrace, h.graceMinutes());

    // DaySessions.BreakRule.of(employee, settings) before shifts: per part
    DaySessions.BreakRule oldBreak = DaySessions.BreakRule.of(
        HrDateUtils.parseTime(e.getBreakStart() != null ? e.getBreakStart()
            : shop.getBreakStart()),
        e.getBreakMinutes() != null ? e.getBreakMinutes() : shop.getBreakMinutes(),
        e.getBreakBufferMinutes() != null ? e.getBreakBufferMinutes()
            : shop.getBreakBufferMinutes());
    assertEquals(oldBreak, DaySessions.BreakRule.of(e, shop, DAY));

    // PresenceEventService.rule before shifts: own hours only when both are set
    boolean own = e.getWorkStart() != null && e.getWorkEnd() != null;
    AwayStretches.Rule rule = PresenceEventService.rule(shop, e, DAY);
    assertEquals(HrDateUtils.parseTime(own ? e.getWorkStart() : shop.getWorkStart()),
        rule.workStart());
    assertEquals(HrDateUtils.parseTime(own ? e.getWorkEnd() : shop.getWorkEnd()),
        rule.workEnd());

    // PunchDayService.workEnd before shifts: own end, else the shop's
    assertEquals(oldEnd, PunchDayService.workEnd(e, shop, DAY));

    // PayrollCalculator.workingMinutes before shifts
    Integer oldMinutes = oldStart == null || oldEnd == null || !oldEnd.isAfter(oldStart) ? null
        : (int) Duration.between(oldStart, oldEnd).toMinutes();
    assertEquals(oldMinutes,
        com.inventory.hr.service.payroll.PayrollCalculator.workingMinutes(e, shop, DAY));

    assertEquals(own ? WorkHours.Source.OWN : WorkHours.Source.SHOP, h.source());
  }
}
