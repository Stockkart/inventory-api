package com.inventory.hr.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayslipTemplate;
import com.inventory.hr.rest.dto.request.UpdateHrSettingsRequest;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.service.WorkDates;
import com.inventory.hr.service.payroll.SalaryStructures;
import com.inventory.hr.utils.PayCycle;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.HashSet;
import org.springframework.stereotype.Component;

@Component
public class HrSettingsValidator {

  static final int MAX_GRACE_MINUTES = 240;
  static final BigDecimal MAX_MULTIPLIER = new BigDecimal("5");
  public static final int MIN_RADIUS_METRES = 30;
  public static final int MAX_RADIUS_METRES = 1_000;
  public static final int MIN_BREAK_MINUTES = 5;
  public static final int MAX_BREAK_MINUTES = 180;
  public static final int MAX_BREAK_BUFFER_MINUTES = 60;
  public static final int MIN_AWAY_AFTER_MINUTES = 5;
  public static final int MAX_AWAY_AFTER_MINUTES = 120;
  /** Shifts (employee-shifts S1.1). */
  public static final int MAX_SHIFTS = 20;
  public static final int MAX_SHIFT_NAME_LENGTH = 30;
  public static final int MAX_SHIFT_GRACE_MINUTES = 120;
  /** Payslip texts (payslip-template P6), counted after trimming. */
  public static final int MAX_PAYSLIP_TITLE = 40;
  public static final int MAX_PAYSLIP_HEADER_NOTE = 100;
  public static final int MAX_PAYSLIP_FOOTER_NOTE = 300;

  /** Field formats and ranges; null fields are not checked (they keep the current value). */
  public void validate(UpdateHrSettingsRequest request) {
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    if (request.getWeeklyOff() != null) {
      validateWeeklyOff(request.getWeeklyOff());
    }
    if (request.getWorkStart() != null && !HrDateUtils.isTime(request.getWorkStart())) {
      throw new ValidationException("Work start must be a time like 09:00");
    }
    if (request.getWorkEnd() != null && !HrDateUtils.isTime(request.getWorkEnd())) {
      throw new ValidationException("Work end must be a time like 21:00");
    }
    if (request.getBreakTime() != null) {
      validateBreak(request.getBreakTime().getBreakStart(),
          request.getBreakTime().getBreakMinutes(),
          request.getBreakTime().getBreakBufferMinutes());
    }
    Integer grace = request.getGraceMinutes();
    if (grace != null && (grace < 0 || grace > MAX_GRACE_MINUTES)) {
      throw new ValidationException("Grace minutes must be between 0 and " + MAX_GRACE_MINUTES);
    }
    BigDecimal halfDay = request.getHalfDayBelowHours();
    if (halfDay != null
        && (halfDay.signum() <= 0 || halfDay.compareTo(new BigDecimal("24")) >= 0)) {
      throw new ValidationException("Half-day hours must be more than 0 and less than 24");
    }
    BigDecimal multiplier = request.getOvertimeMultiplier();
    if (multiplier != null
        && (multiplier.compareTo(BigDecimal.ONE) < 0 || multiplier.compareTo(MAX_MULTIPLIER) > 0)) {
      throw new ValidationException("Overtime multiplier must be between 1 and 5");
    }
    Integer startDay = request.getPayCycleStartDay();
    if (startDay != null
        && (startDay < PayCycle.MIN_START_DAY || startDay > PayCycle.MAX_START_DAY)) {
      throw new ValidationException("The salary month must start on a day from "
          + PayCycle.MIN_START_DAY + " to " + PayCycle.MAX_START_DAY);
    }
    Integer remind = request.getLockReminderDays();
    if (remind != null && (remind < 0 || remind > PayCycle.MAX_LOCK_REMINDER_DAYS)) {
      throw new ValidationException("The reminder must be from 0 to "
          + PayCycle.MAX_LOCK_REMINDER_DAYS + " days before attendance closes");
    }
    Integer review = request.getReviewDays();
    if (review != null && (review < 1 || review > PayCycle.MAX_REVIEW_DAYS)) {
      throw new ValidationException("The payroll review must take from 1 to "
          + PayCycle.MAX_REVIEW_DAYS + " days");
    }
    if (request.getSalaryStructure() != null) {
      SalaryStructures.validate(request.getSalaryStructure());
    }
    if (request.getAttendanceCapture() != null) {
      validateAttendanceCaptureChange(request.getAttendanceCapture());
    }
    if (request.getStatutory() != null
        && Boolean.TRUE.equals(request.getStatutory().getPtEnabled())
        && request.getStatutory().getPtState() == null) {
      throw new ValidationException("Choose the state for professional tax");
    }
    if (request.getPayslip() != null) {
      validatePayslip(request.getPayslip());
    }
  }

  /**
   * The payslip template (payslip-template T1.2), also the body of the preview: texts within
   * their lengths after trimming; the title on one line, the notes may break lines. Layout and
   * colour are enums, so an unknown value never gets this far.
   */
  public void validatePayslip(PayslipTemplate template) {
    if (template == null) {
      throw new ValidationException("Payslip template cannot be null");
    }
    checkText(template.getTitle(), MAX_PAYSLIP_TITLE, false, "The payslip title");
    checkText(template.getHeaderNote(), MAX_PAYSLIP_HEADER_NOTE, true, "The note under the header");
    checkText(template.getFooterNote(), MAX_PAYSLIP_FOOTER_NOTE, true, "The footer note");
  }

  private static void checkText(String value, int max, boolean lineBreaks, String what) {
    if (value == null) {
      return;
    }
    String text = value.trim();
    if (text.codePointCount(0, text.length()) > max) {
      throw new ValidationException(what + " can be at most " + max + " characters");
    }
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (Character.isISOControl(c) && !(lineBreaks && (c == '\n' || c == '\r'))) {
        throw new ValidationException(what + (lineBreaks
            ? " can hold only plain text" : " must be plain text on one line"));
      }
    }
  }

  /**
   * The break of the shop or of one employee (team-app-fixes R14.1): start and length together,
   * or neither (no break); length 5–180, buffer 0–60 and only with a break; the window plus
   * buffer must end before midnight.
   */
  public static void validateBreak(String start, Integer minutes, Integer buffer) {
    validateBreak(start, minutes, buffer, false);
  }

  /**
   * {@link #validateBreak(String, Integer, Integer)}; with {@code overnightHours} (a night shift or
   * own hours that cross midnight, employee-shifts S6.6) the window plus buffer may run into the
   * next morning, and whether it lies inside the hours is the caller's check.
   */
  public static void validateBreak(String start, Integer minutes, Integer buffer,
      boolean overnightHours) {
    if (start == null && minutes == null) {
      if (buffer != null) {
        throw new ValidationException("Set the break start and length before the buffer");
      }
      return;
    }
    if (start == null || !HrDateUtils.isTime(start)) {
      throw new ValidationException("Break start must be a time like 13:00");
    }
    if (minutes == null || minutes < MIN_BREAK_MINUTES || minutes > MAX_BREAK_MINUTES) {
      throw new ValidationException("Break length must be between " + MIN_BREAK_MINUTES
          + " and " + MAX_BREAK_MINUTES + " minutes");
    }
    if (buffer != null && (buffer < 0 || buffer > MAX_BREAK_BUFFER_MINUTES)) {
      throw new ValidationException("Break buffer must be between 0 and "
          + MAX_BREAK_BUFFER_MINUTES + " minutes");
    }
    LocalTime t = HrDateUtils.parseTime(start);
    int end = t.getHour() * 60 + t.getMinute() + minutes + (buffer != null ? buffer : 0);
    if (!overnightHours && end >= 24 * 60) {
      throw new ValidationException("The break and its buffer must end before midnight");
    }
  }

  /** Ranges of the fields sent; null fields keep the stored value and are not checked. */
  static void validateAttendanceCaptureChange(UpdateHrSettingsRequest.AttendanceCaptureChange c) {
    // written as !(in range) so NaN fails too
    if (c.getShopLat() != null && !(c.getShopLat() >= -90 && c.getShopLat() <= 90)) {
      throw new ValidationException("Shop latitude must be between -90 and 90");
    }
    if (c.getShopLng() != null && !(c.getShopLng() >= -180 && c.getShopLng() <= 180)) {
      throw new ValidationException("Shop longitude must be between -180 and 180");
    }
    Integer radius = c.getRadiusMetres();
    if (radius != null && (radius < MIN_RADIUS_METRES || radius > MAX_RADIUS_METRES)) {
      throw new ValidationException("The shop radius must be between " + MIN_RADIUS_METRES
          + " and " + MAX_RADIUS_METRES + " metres");
    }
    UpdateHrSettingsRequest.AwayAlertsChange away = c.getAwayAlerts();
    if (away != null && away.getAwayAfterMinutes() != null
        && (away.getAwayAfterMinutes() < MIN_AWAY_AFTER_MINUTES
            || away.getAwayAfterMinutes() > MAX_AWAY_AFTER_MINUTES)) {
      throw new ValidationException("Away time must be between " + MIN_AWAY_AFTER_MINUTES
          + " and " + MAX_AWAY_AFTER_MINUTES + " minutes");
    }
  }

  /**
   * Checked on the merged values when a save sends Away alerts (away-alerts L2.1): turning them on
   * needs the location check on, the shop location set and the Attendance app on. The refusal
   * names every missing one. A save that does not send Away alerts is not refused for them, so
   * turning the location check or the app off still works; the alerts then stop by themselves
   * ({@code HrSettingsService.awayAlertsActive}).
   */
  public void validateAwayAlerts(HrSettings.AttendanceCapture merged) {
    if (merged.getAwayAlerts() == null
        || !Boolean.TRUE.equals(merged.getAwayAlerts().getEnabled())) {
      return;
    }
    java.util.List<String> missing = new java.util.ArrayList<>();
    if (!Boolean.TRUE.equals(merged.getLocationCheck())) {
      missing.add("turn on the location check");
    }
    if (merged.getShopLat() == null || merged.getShopLng() == null) {
      missing.add("set the shop location");
    }
    if (!Boolean.TRUE.equals(merged.getBiometricApp())) {
      missing.add("turn on the Attendance app");
    }
    if (!missing.isEmpty()) {
      String list = missing.size() == 1 ? missing.get(0)
          : String.join(", ", missing.subList(0, missing.size() - 1)) + " and "
              + missing.get(missing.size() - 1);
      throw new ValidationException("To turn on Away alerts, first " + list);
    }
  }

  /**
   * Checked on the merged values (the coordinates may be stored already): the location check
   * needs the shop's location. {@code biometricApp} is deliberately not coupled to
   * {@code selfCheckIn} or {@code locationCheck} (R1.2); the "turn on Location check" warning of
   * R1.6 is shown by the frontend and never blocks saving.
   */
  public void validateAttendanceCapture(HrSettings.AttendanceCapture merged) {
    if (Boolean.TRUE.equals(merged.getLocationCheck())
        && (merged.getShopLat() == null || merged.getShopLng() == null)) {
      throw new ValidationException(
          "Set the shop location (Use my current location, in the shop) before turning on the "
              + "location check");
    }
  }

  /**
   * The shop's shifts as they will be saved (employee-shifts S1.1, D9): at most 20, names 1–30
   * characters and unique ignoring case, HH:mm start and end that differ, at most 16 hours long
   * (an end earlier than the start is the next morning: a night shift, S6.1), grace 0–120. A
   * shift that sets any break part is checked with the shop's break filling the blanks: start and
   * length must then both exist, keep the shop break's ranges and sit inside the shift (also
   * across midnight, S6.6).
   *
   * @param shop effective settings with this save applied (the shop's break)
   */
  public static void validateShifts(java.util.List<HrSettings.Shift> shifts, HrSettings shop) {
    if (shifts == null) {
      return;
    }
    if (shifts.size() > MAX_SHIFTS) {
      throw new ValidationException("A shop may have at most " + MAX_SHIFTS + " shifts");
    }
    java.util.Set<String> names = new HashSet<>();
    for (HrSettings.Shift shift : shifts) {
      if (shift == null) {
        throw new ValidationException("Each shift needs a name, a start and an end");
      }
      String name = shift.getName() != null ? shift.getName().trim() : "";
      if (name.isEmpty() || name.length() > MAX_SHIFT_NAME_LENGTH) {
        throw new ValidationException("A shift name must have 1 to " + MAX_SHIFT_NAME_LENGTH
            + " characters");
      }
      if (!names.add(name.toLowerCase(java.util.Locale.ROOT))) {
        throw new ValidationException("There is already a shift called " + name);
      }
      if (!HrDateUtils.isTime(shift.getWorkStart()) || !HrDateUtils.isTime(shift.getWorkEnd())) {
        throw new ValidationException(name + ": start and end must be times like 09:00");
      }
      LocalTime start = HrDateUtils.parseTime(shift.getWorkStart());
      LocalTime end = HrDateUtils.parseTime(shift.getWorkEnd());
      try {
        validateLength(start, end);
      } catch (ValidationException e) {
        throw new ValidationException(name + ": " + e.getMessage());
      }
      Integer grace = shift.getGraceMinutes();
      if (grace != null && (grace < 0 || grace > MAX_SHIFT_GRACE_MINUTES)) {
        throw new ValidationException(name + ": grace must be between 0 and "
            + MAX_SHIFT_GRACE_MINUTES + " minutes");
      }
      validateShiftBreak(name, shift, start, end, shop);
    }
  }

  private static void validateShiftBreak(String name, HrSettings.Shift shift, LocalTime start,
      LocalTime end, HrSettings shop) {
    if (shift.getBreakStart() == null && shift.getBreakMinutes() == null
        && shift.getBreakBufferMinutes() == null) {
      return;
    }
    if (shift.getBreakStart() != null && !HrDateUtils.isTime(shift.getBreakStart())) {
      throw new ValidationException(name + ": break start must be a time like 13:00");
    }
    String breakStart = shift.getBreakStart() != null ? shift.getBreakStart()
        : shop != null ? shop.getBreakStart() : null;
    Integer minutes = shift.getBreakMinutes() != null ? shift.getBreakMinutes()
        : shop != null ? shop.getBreakMinutes() : null;
    Integer buffer = shift.getBreakBufferMinutes() != null ? shift.getBreakBufferMinutes()
        : shop != null ? shop.getBreakBufferMinutes() : null;
    if (breakStart == null || minutes == null) {
      throw new ValidationException(name + ": set the break start and length, here or in the "
          + "shop's hours, before a break part");
    }
    try {
      validateBreak(breakStart, minutes, buffer, end.isBefore(start));
    } catch (ValidationException e) {
      throw new ValidationException(name + ": " + e.getMessage());
    }
    if (!breakInside(HrDateUtils.parseTime(breakStart), minutes, start, end)) {
      throw new ValidationException(name + ": the break must be inside the shift");
    }
  }

  /**
   * Start and end of a shift or own hours (employee-shifts S1.1, D9): different, and at most
   * {@value WorkDates#MAX_HOURS_MINUTES} minutes long; an end earlier than the start is on the
   * next morning.
   */
  public static void validateLength(LocalTime start, LocalTime end) {
    if (start.equals(end)) {
      throw new ValidationException("the end must differ from the start");
    }
    int length = WorkDates.minuteOf(end) - WorkDates.minuteOf(start);
    if (length < 0) {
      length += WorkDates.DAY_MINUTES;
    }
    if (length > WorkDates.MAX_HOURS_MINUTES) {
      throw new ValidationException("hours may be at most 16 hours long");
    }
  }

  /**
   * The break {@code [from, from + minutes]} lies inside {@code [start, end]}; with an end earlier
   * than the start both run into the next morning (a break at 02:00 in 22:00–06:00 is inside,
   * employee-shifts S6.6).
   */
  public static boolean breakInside(LocalTime from, int minutes, LocalTime start, LocalTime end) {
    int s = WorkDates.minuteOf(start);
    int e = WorkDates.minuteOf(end);
    int b = WorkDates.minuteOf(from);
    if (e < s) {
      e += WorkDates.DAY_MINUTES;
      if (b < s) {
        b += WorkDates.DAY_MINUTES;
      }
    }
    return b >= s && b + minutes <= e;
  }

  /** Start before end, checked on the merged values (one side may come from the stored row). */
  public void validateHours(String workStart, String workEnd) {
    if (HrDateUtils.parseTime(workStart) == null || HrDateUtils.parseTime(workEnd) == null
        || !HrDateUtils.parseTime(workStart).isBefore(HrDateUtils.parseTime(workEnd))) {
      throw new ValidationException("Work start must be before work end (no overnight hours)");
    }
  }

  private static void validateWeeklyOff(UpdateHrSettingsRequest.WeeklyOffChange change) {
    if (!HrDateUtils.isPeriod(change.getEffectiveFrom())) {
      throw new ValidationException("Weekly off needs the month it starts in, like 2025-04");
    }
    if (change.getDays() == null || change.getDays().isEmpty()) {
      throw new ValidationException("Choose at least one weekly off day");
    }
    // stream check: List.of(...).contains(null) would throw instead of answering
    if (change.getDays().stream().anyMatch(java.util.Objects::isNull)) {
      throw new ValidationException("Weekly off days must be days of the week");
    }
    if (new HashSet<DayOfWeek>(change.getDays()).size() != change.getDays().size()) {
      throw new ValidationException("Each weekly off day may appear only once");
    }
    if (change.getDays().size() >= DayOfWeek.values().length) {
      throw new ValidationException("At least one day of the week must be a working day");
    }
  }
}
