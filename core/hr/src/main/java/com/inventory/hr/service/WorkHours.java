package com.inventory.hr.service;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.utils.HrDateUtils;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;

/**
 * The working hours of one employee on one date (employee-shifts S3.1, D2). Pure: no repository,
 * clock or Spring bean. Every reader of hours (day status, sessions, payroll overtime, Away
 * alerts, the automatic check-out) asks here instead of reading the fields itself.
 *
 * <p>Per part: the employee's own value, else the value of the shift that applies on the date,
 * else the shop's. Own start and end count as a whole (both set, as the employee form requires);
 * the break counts per part, as before shifts. A shift change pointing at a deleted shift means
 * the shop's hours (D6). With no shifts and no shift changes the result is the old inline rule.
 */
public final class WorkHours {

  private WorkHours() {}

  /** Where the start and end came from. */
  public enum Source {
    OWN,
    SHIFT,
    SHOP
  }

  /**
   * @param start null when the shop has none (never after defaults)
   * @param breakStart null = no break part set anywhere
   * @param graceMinutes the shift's grace, else the shop's, else 0
   * @param shiftId the shift that applies on the date (also when own hours win); null = none
   * @param shiftName its name; null = none
   */
  public record DayHours(LocalTime start, LocalTime end, LocalTime breakStart,
      Integer breakMinutes, Integer breakBufferMinutes, int graceMinutes, Source source,
      String shiftId, String shiftName) {}

  /**
   * @param settings effective settings (defaults filled in); null = no shop values
   * @param employee needs {@code workStart}, {@code workEnd}, the break fields and {@code
   *     shiftChanges}; null = the shop's hours
   * @param date the day; null = no shift applies
   */
  public static DayHours forDay(HrSettings settings, Employee employee, LocalDate date) {
    HrSettings.Shift shift = shiftOn(settings, employee, date);
    boolean own = employee != null && employee.getWorkStart() != null
        && employee.getWorkEnd() != null;
    String start;
    String end;
    Source source;
    if (own) {
      start = employee.getWorkStart();
      end = employee.getWorkEnd();
      source = Source.OWN;
    } else if (shift != null) {
      start = shift.getWorkStart();
      end = shift.getWorkEnd();
      source = Source.SHIFT;
    } else {
      start = settings != null ? settings.getWorkStart() : null;
      end = settings != null ? settings.getWorkEnd() : null;
      source = Source.SHOP;
    }
    String breakStart = pick(employee != null ? employee.getBreakStart() : null,
        shift != null ? shift.getBreakStart() : null,
        settings != null ? settings.getBreakStart() : null);
    Integer breakMinutes = pick(employee != null ? employee.getBreakMinutes() : null,
        shift != null ? shift.getBreakMinutes() : null,
        settings != null ? settings.getBreakMinutes() : null);
    Integer buffer = pick(employee != null ? employee.getBreakBufferMinutes() : null,
        shift != null ? shift.getBreakBufferMinutes() : null,
        settings != null ? settings.getBreakBufferMinutes() : null);
    Integer grace = pick(null, shift != null ? shift.getGraceMinutes() : null,
        settings != null ? settings.getGraceMinutes() : null);
    return new DayHours(HrDateUtils.parseTime(start), HrDateUtils.parseTime(end),
        HrDateUtils.parseTime(breakStart), breakMinutes, buffer, grace != null ? grace : 0,
        source, shift != null ? shift.getId() : null, shift != null ? shift.getName() : null);
  }

  /**
   * The shift of the employee on {@code date}: the latest change with {@code from <= date}, when
   * it names a shift that still exists; null = the shop's hours.
   */
  public static HrSettings.Shift shiftOn(HrSettings settings, Employee employee, LocalDate date) {
    if (employee == null || date == null) {
      return null;
    }
    Employee.ShiftChange change = changeOn(employee.getShiftChanges(), date);
    return change != null ? shift(settings, change.getShiftId()) : null;
  }

  /** Latest entry with {@code from <= date}; null when none applies yet. */
  public static Employee.ShiftChange changeOn(List<Employee.ShiftChange> changes,
      LocalDate date) {
    if (changes == null || changes.isEmpty() || date == null) {
      return null;
    }
    String day = HrDateUtils.format(date);
    return changes.stream()
        .filter(c -> c != null && c.getFrom() != null && c.getFrom().compareTo(day) <= 0)
        .max(Comparator.comparing(Employee.ShiftChange::getFrom))
        .orElse(null);
  }

  /** The shop's shift with this id; null for a null id or a deleted shift. */
  public static HrSettings.Shift shift(HrSettings settings, String shiftId) {
    if (shiftId == null || settings == null || settings.getShifts() == null) {
      return null;
    }
    for (HrSettings.Shift s : settings.getShifts()) {
      if (shiftId.equals(s.getId())) {
        return s;
      }
    }
    return null;
  }

  private static <T> T pick(T own, T shift, T shop) {
    return own != null ? own : shift != null ? shift : shop;
  }
}
