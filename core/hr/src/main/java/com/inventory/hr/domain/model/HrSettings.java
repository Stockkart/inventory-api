package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.LeaveYearStartMonth;
import com.inventory.hr.domain.model.enums.OutsideAction;
import com.inventory.hr.domain.model.enums.PerDayBasis;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * HR working rules of one shop (R2), unique {@code shopId}. Not stored until first saved; until
 * then {@code HrSettingsService} serves the defaults noted per field.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_settings")
public class HrSettings {

  @Id private String id;
  private String shopId;
  /**
   * Weekly-off days over time; the latest entry with {@code effectiveFrom <= period} applies.
   * Empty or null = Sunday from the start of time.
   */
  private List<WeeklyOffEntry> weeklyOffSchedule = new ArrayList<>();
  /** HH:mm; null = 09:00. */
  private String workStart;
  /** HH:mm; null = 21:00. */
  private String workEnd;
  /** null = 15. */
  private Integer graceMinutes;
  /**
   * HH:mm the unpaid break starts (team-app-fixes R14.1); null = no break (with {@code
   * breakMinutes}). An employee may override each break field, like the work hours.
   */
  private String breakStart;
  /** Break length, 5–180 minutes; null = no break. */
  private Integer breakMinutes;
  /** Minutes after the break end before a return counts as "late from break", 0–60; null = 0. */
  private Integer breakBufferMinutes;
  /** null = 4 hours. */
  private BigDecimal halfDayBelowHours;
  /** null = false. */
  private Boolean overtimeEnabled;
  /** null = 1.5. */
  private BigDecimal overtimeMultiplier;
  /** null = CALENDAR_DAYS. */
  private PerDayBasis perDayBasis;
  /** null = JANUARY. */
  private LeaveYearStartMonth leaveYearStartMonth;
  /**
   * Day 1–28 the salary month starts on; null = 1 (calendar month). See {@code PayCycle}. Can be
   * changed only while no payroll run is FINALISING, FINALISED or REOPENING.
   */
  private Integer payCycleStartDay;
  /**
   * Days before a pay cycle's last day that approvers and workers are reminded to finish leave and
   * attendance (payroll-cycle P3.1); 0 = no reminder, null = 2.
   */
  private Integer lockReminderDays;
  /**
   * Days after a pay cycle closes for the payroll review (payroll-cycle P2–P4); null = 3. When they
   * pass without a submit, the payroll people are reminded; nothing finalises by itself.
   */
  private Integer reviewDays;
  /** How monthly and yearly salaries are split on payslips (salary-structure S2); null = off. */
  private SalaryStructure salaryStructure;
  /** PF, ESI and professional tax switches (statutory T1); null = all off. */
  private StatutorySettings statutory;
  /** How attendance is captured besides manual marks; null = everything off (defaults below). */
  private AttendanceCapture attendanceCapture;
  /**
   * Named shifts (employee-shifts S1.1), at most 20, names unique ignoring case; null or empty =
   * none. Given to employees by date through {@code Employee.shiftChanges}.
   */
  private List<Shift> shifts;
  /** How the shop's payslips look (payslip-template T1); null = today's payslip. */
  private PayslipTemplate payslip;
  /** Optimistic lock; a lost update returns 409 HR_CONCURRENT_UPDATE. null = never saved. */
  @Version private Long revision;
  private Instant createdAt;
  private Instant updatedAt;
  private String updatedByUserId;

  /**
   * Self check-in, the Attendance app and their location check (R1, R3). The shop's own
   * coordinates are stored; an employee's never are.
   */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class AttendanceCapture {
    /** null = false. */
    private Boolean selfCheckIn;
    /**
     * Biometric app check-in; null = false. Independent of {@code selfCheckIn}: flipping one never
     * changes how the other accepts or refuses (R1.2).
     */
    private Boolean biometricApp;
    /** null = false. Needs {@code shopLat}/{@code shopLng}. */
    private Boolean locationCheck;
    /** Degrees, −90..90; null = not set. */
    private Double shopLat;
    /** Degrees, −180..180; null = not set. */
    private Double shopLng;
    /** 30–1,000; null = 100. */
    private Integer radiusMetres;
    /** null = BLOCK. */
    private OutsideAction outsideAction;
    /**
     * Away alerts (away-alerts L2.1); null = off with the defaults of {@link AwayAlerts}. Needs
     * {@code locationCheck}, the shop location and {@code biometricApp}.
     */
    private AwayAlerts awayAlerts;

    /** The seven fields from before Away alerts; {@code awayAlerts} stays null (off). */
    public AttendanceCapture(Boolean selfCheckIn, Boolean biometricApp, Boolean locationCheck,
        Double shopLat, Double shopLng, Integer radiusMetres, OutsideAction outsideAction) {
      this(selfCheckIn, biometricApp, locationCheck, shopLat, shopLng, radiusMetres,
          outsideAction, null);
    }
  }

  /**
   * Away alerts (away-alerts L2.1, D4): while a worker is checked in, the phone reports leaving
   * and coming back to the shop circle; a stretch away of at least {@code awayAfterMinutes} flags
   * the day and raises bell alerts. Every null field means its default.
   */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class AwayAlerts {
    /** null = false. */
    private Boolean enabled;
    /** 5–120; null = 10. */
    private Integer awayAfterMinutes;
    /** Alert the people who mark attendance; null = true. */
    private Boolean notifyApprovers;
    /** Tell the worker; null = true. */
    private Boolean notifyWorker;
    /** Count only stretches that overlap the employee's work hours; null = true. */
    private Boolean workHoursOnly;
  }

  /**
   * One named shift (employee-shifts S1.1, D1): its own start and end, and optionally its own
   * break and grace. A null optional part uses the shop's value. Same day only (no night shifts,
   * D9).
   */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Shift {
    /** UUID string; kept when the shift is edited (S1.2). */
    private String id;
    /** 1–30 characters. */
    private String name;
    /** HH:mm. */
    private String workStart;
    /** HH:mm, after {@code workStart}. */
    private String workEnd;
    /** HH:mm; null = the shop's break start. */
    private String breakStart;
    /** 5–180; null = the shop's break length. */
    private Integer breakMinutes;
    /** 0–60; null = the shop's buffer. */
    private Integer breakBufferMinutes;
    /** 0–120; null = the shop's grace. */
    private Integer graceMinutes;
  }

  /** Weekly-off days that apply from {@code effectiveFrom} (YYYY-MM) on. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class WeeklyOffEntry {
    private String effectiveFrom;
    private List<DayOfWeek> days = new ArrayList<>();
  }
}
