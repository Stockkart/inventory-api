package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.enums.LeaveYearStartMonth;
import com.inventory.hr.domain.model.enums.OutsideAction;
import com.inventory.hr.domain.model.enums.PerDayBasis;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.List;
import lombok.Data;
import lombok.NoArgsConstructor;

/** HR settings with defaults filled in. {@code saved = false} means nothing is stored yet. */
@Data
@NoArgsConstructor
public class HrSettingsResponse {
  private boolean saved;
  private List<WeeklyOffEntryDto> weeklyOffSchedule;
  /** Weekly-off days that apply this month. */
  private List<DayOfWeek> currentWeeklyOffDays;
  /** Salary month (PayCycle, YYYY-MM) containing today; computed, read-only. */
  private String currentSalaryPeriod;
  private String workStart;
  private String workEnd;
  private Integer graceMinutes;
  /** HH:mm the unpaid break starts; null = no break (team-app-fixes R14.1). */
  private String breakStart;
  /** Break length in minutes; null = no break. */
  private Integer breakMinutes;
  /** Minutes after the break end before "late from break"; null = no break, else 0–60. */
  private Integer breakBufferMinutes;
  private BigDecimal halfDayBelowHours;
  private Boolean overtimeEnabled;
  private BigDecimal overtimeMultiplier;
  private PerDayBasis perDayBasis;
  private LeaveYearStartMonth leaveYearStartMonth;
  /** Day 1–28 the salary month starts on (default 1 = calendar month). */
  private Integer payCycleStartDay;
  /** Days before the cycle closes to remind (default 2, 0 = none). */
  private Integer lockReminderDays;
  /** Days for the payroll review after the cycle closes (default 3). */
  private Integer reviewDays;
  /** The shop's salary structure; null = never set (off). */
  private com.inventory.hr.domain.model.SalaryStructure salaryStructure;
  /** PF, ESI and professional tax switches; every switch filled in (false = off). */
  private com.inventory.hr.domain.model.StatutorySettings statutory;
  /** Self check-in, biometric app and location check, defaults filled in. */
  private AttendanceCaptureDto attendanceCapture;
  /** The payslip template with every default filled in (payslip-template T1); never null. */
  private com.inventory.hr.domain.model.PayslipTemplate payslip;
  /**
   * Whether the shop has the bill pictures the payslip can show (T2.1), so the settings can say
   * "No logo yet. Add it in Profile → Invoice."
   */
  private PayslipPicturesDto payslipPictures;
  /**
   * Current (not exited) employees with an active paired Attendance app phone, as of this read
   * (R1.9). Shown whatever the biometric app switch says.
   */
  private long pairedEmployeeCount;
  /** The shop's shifts as stored, blanks kept (employee-shifts S1.1); never null. */
  private List<ShiftDto> shifts;
  /** Send back on PUT for lost-update protection; null = never saved. */
  private Long revision;
  private Instant updatedAt;

  @Data
  @NoArgsConstructor
  public static class AttendanceCaptureDto {
    private boolean selfCheckIn;
    /** Biometric app check-in; off by default for every shop (R1.1). */
    private boolean biometricApp;
    private boolean locationCheck;
    /** null = shop location not set yet. */
    private Double shopLat;
    private Double shopLng;
    private int radiusMetres;
    private OutsideAction outsideAction;
    /** Away alerts with every default filled in (away-alerts L2.1); never null. */
    private AwayAlertsDto awayAlerts;
  }

  /** {@code attendanceCapture.awayAlerts}. */
  @Data
  @NoArgsConstructor
  public static class AwayAlertsDto {
    private boolean enabled;
    private int awayAfterMinutes;
    private boolean notifyApprovers;
    private boolean notifyWorker;
    private boolean workHoursOnly;
  }

  /** {@code payslipPictures}: uploaded and switched on for bills (Profile → Invoice). */
  @Data
  @NoArgsConstructor
  @lombok.AllArgsConstructor
  public static class PayslipPicturesDto {
    private boolean logo;
    private boolean signature;
  }

  @Data
  @NoArgsConstructor
  public static class WeeklyOffEntryDto {
    private String effectiveFrom;
    private List<DayOfWeek> days;
  }

  /** One shift (employee-shifts S1.1, S1.4); a null optional part = the shop's value. */
  @Data
  @NoArgsConstructor
  public static class ShiftDto {
    private String id;
    private String name;
    private String workStart;
    private String workEnd;
    private String breakStart;
    private Integer breakMinutes;
    private Integer breakBufferMinutes;
    private Integer graceMinutes;
    /** Current employees whose shift today is this one. */
    private long activeEmployees;
  }
}
