package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** One resolver for an employee's hours on a date (employee-shifts S3.1, D2). */
class WorkHoursTest {

  private static final LocalDate MON = LocalDate.of(2027, 1, 4);

  private static HrSettings shop() {
    HrSettings s = new HrSettings();
    s.setWorkStart("09:00");
    s.setWorkEnd("21:00");
    s.setGraceMinutes(15);
    s.setBreakStart("13:00");
    s.setBreakMinutes(30);
    s.setBreakBufferMinutes(5);
    List<HrSettings.Shift> shifts = new ArrayList<>();
    shifts.add(new HrSettings.Shift("m", "Morning", "07:00", "15:00", "11:00", null, null, 5));
    shifts.add(new HrSettings.Shift("e", "Evening", "15:00", "23:00", null, null, null, null));
    s.setShifts(shifts);
    return s;
  }

  private static Employee on(String... fromAndShift) {
    Employee e = new Employee();
    List<Employee.ShiftChange> changes = new ArrayList<>();
    for (int i = 0; i < fromAndShift.length; i += 2) {
      changes.add(new Employee.ShiftChange(fromAndShift[i], fromAndShift[i + 1], Instant.EPOCH,
          "u"));
    }
    e.setShiftChanges(changes);
    return e;
  }

  @Test
  void noShiftMeansTheShopsHours() {
    WorkHours.DayHours h = WorkHours.forDay(shop(), new Employee(), MON);
    assertEquals(WorkHours.Source.SHOP, h.source());
    assertEquals(LocalTime.of(9, 0), h.start());
    assertEquals(LocalTime.of(21, 0), h.end());
    assertEquals(15, h.graceMinutes());
    assertEquals(LocalTime.of(13, 0), h.breakStart());
    assertNull(h.shiftName());
  }

  @Test
  void aShiftGivesItsHoursAndBlankPartsAreTheShops() {
    WorkHours.DayHours h = WorkHours.forDay(shop(), on("2027-01-01", "m"), MON);
    assertEquals(WorkHours.Source.SHIFT, h.source());
    assertEquals("Morning", h.shiftName());
    assertEquals(LocalTime.of(7, 0), h.start());
    assertEquals(LocalTime.of(15, 0), h.end());
    assertEquals(LocalTime.of(11, 0), h.breakStart());
    assertEquals(30, h.breakMinutes(), "blank length = the shop's");
    assertEquals(5, h.breakBufferMinutes());
    assertEquals(5, h.graceMinutes());
    WorkHours.DayHours evening = WorkHours.forDay(shop(), on("2027-01-01", "e"), MON);
    assertEquals(15, evening.graceMinutes(), "blank grace = the shop's");
  }

  @Test
  void theLatestChangeOnOrBeforeTheDayApplies() {
    Employee e = on("2027-01-01", "m", "2027-01-04", "e", "2027-01-10", null);
    assertEquals(WorkHours.Source.SHOP,
        WorkHours.forDay(shop(), e, LocalDate.of(2026, 12, 31)).source());
    assertEquals("Morning", WorkHours.forDay(shop(), e, LocalDate.of(2027, 1, 3)).shiftName());
    assertEquals("Evening", WorkHours.forDay(shop(), e, MON).shiftName());
    WorkHours.DayHours later = WorkHours.forDay(shop(), e, LocalDate.of(2027, 1, 10));
    assertEquals(WorkHours.Source.SHOP, later.source(), "Shop hours takes them off the shift");
    assertNull(later.shiftId());
  }

  @Test
  void ownHoursWinAsAPairAndOwnBreakWinsPerPart() {
    Employee e = on("2027-01-01", "m");
    e.setWorkStart("10:00");
    e.setWorkEnd("18:00");
    e.setBreakMinutes(45);
    WorkHours.DayHours h = WorkHours.forDay(shop(), e, MON);
    assertEquals(WorkHours.Source.OWN, h.source());
    assertEquals(LocalTime.of(10, 0), h.start());
    assertEquals(LocalTime.of(18, 0), h.end());
    assertEquals(LocalTime.of(11, 0), h.breakStart(), "the shift's break start");
    assertEquals(45, h.breakMinutes(), "own length");
    assertEquals(5, h.graceMinutes(), "grace is never own");
    assertEquals("Morning", h.shiftName(), "the shift is still named");
  }

  @Test
  void aDeletedShiftMeansTheShopsHours() {
    WorkHours.DayHours h = WorkHours.forDay(shop(), on("2027-01-01", "gone"), MON);
    assertEquals(WorkHours.Source.SHOP, h.source());
    assertEquals(LocalTime.of(9, 0), h.start());
  }

  @Test
  void missingInputsAreSafe() {
    WorkHours.DayHours h = WorkHours.forDay(null, null, null);
    assertEquals(WorkHours.Source.SHOP, h.source());
    assertNull(h.start());
    assertEquals(0, h.graceMinutes());
    assertNull(WorkHours.shiftOn(shop(), on("2027-01-01", "m"), null));
  }
}
