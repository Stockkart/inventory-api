package com.inventory.hr.rest.dto.request;

import com.inventory.hr.domain.model.enums.LeaveYearStartMonth;
import com.inventory.hr.domain.model.enums.OutsideAction;
import com.inventory.hr.domain.model.enums.PerDayBasis;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.List;
import lombok.Data;

/** HR settings change. A null field keeps its current value (or default). */
@Data
public class UpdateHrSettingsRequest {
  /** New weekly-off days and the month they start in; null = weekly off unchanged. */
  private WeeklyOffChange weeklyOff;
  /** HH:mm. */
  private String workStart;
  /** HH:mm. */
  private String workEnd;
  private Integer graceMinutes;
  /**
   * The unpaid break (team-app-fixes R14.1), replaced as a whole; null = unchanged. A break with
   * no {@code breakStart} and no {@code breakMinutes} turns the break off.
   */
  private BreakChange breakTime;
  private BigDecimal halfDayBelowHours;
  private Boolean overtimeEnabled;
  private BigDecimal overtimeMultiplier;
  private PerDayBasis perDayBasis;
  private LeaveYearStartMonth leaveYearStartMonth;
  /**
   * Day 1–28 the salary month starts on; null = unchanged. Refused (409 HR_RUN_STATE_CONFLICT)
   * once any payroll run is FINALISING, FINALISED or REOPENING.
   */
  private Integer payCycleStartDay;
  /** Days before the cycle closes to remind (0–7, 0 = none); null = unchanged. */
  private Integer lockReminderDays;
  /** Days for the payroll review after the cycle closes (1–10); null = unchanged. */
  private Integer reviewDays;
  /** The shop's salary structure, replaced as a whole; null = unchanged (salary-structure S2). */
  private com.inventory.hr.domain.model.SalaryStructure salaryStructure;
  /** PF, ESI and professional tax switches, replaced as a whole; null = unchanged (T1). */
  private com.inventory.hr.domain.model.StatutorySettings statutory;
  /** Self check-in and location check; null = unchanged, and so is every null field inside. */
  private AttendanceCaptureChange attendanceCapture;
  /**
   * The shop's shifts, replaced as a whole (employee-shifts S1.2); null = unchanged. A shift with
   * a known {@code id} is that shift edited; one without an id is new. A shift left out is
   * removed, unless someone is on it today or later (409 HR_SHIFT_IN_USE).
   */
  private List<com.inventory.hr.domain.model.HrSettings.Shift> shifts;
  /**
   * The payslip template, replaced as a whole (payslip-template T1.2); null = unchanged. A null
   * field inside means its default.
   */
  private com.inventory.hr.domain.model.PayslipTemplate payslip;
  /**
   * Revision the client last read; required once settings are saved (stale = 409), null on the
   * first save.
   */
  private Long revision;

  /** Partial change of {@code attendanceCapture}: a null field keeps its current value. */
  @Data
  public static class AttendanceCaptureChange {
    private Boolean selfCheckIn;
    /**
     * Biometric app check-in (R1.1). Independent of {@code selfCheckIn} and {@code locationCheck}:
     * no server-side coupling (R1.2); the "turn on Location check" warning is a frontend concern
     * (R1.6).
     */
    private Boolean biometricApp;
    private Boolean locationCheck;
    /** The shop's own location ("Use my current location" in the shop), −90..90. */
    private Double shopLat;
    /** −180..180. */
    private Double shopLng;
    /** 30–1,000. */
    private Integer radiusMetres;
    private OutsideAction outsideAction;
    /**
     * Away alerts (away-alerts L2.1), replaced as a whole like {@code breakTime}; null =
     * unchanged. A null field inside means its default.
     */
    private AwayAlertsChange awayAlerts;
  }

  /** Away alerts, replaced as a whole. */
  @Data
  public static class AwayAlertsChange {
    /** null = false. Turning it on needs the location check, the shop location and the app. */
    private Boolean enabled;
    /** 5–120; null = 10. */
    private Integer awayAfterMinutes;
    /** null = true. */
    private Boolean notifyApprovers;
    /** null = true. */
    private Boolean notifyWorker;
    /** null = true. */
    private Boolean workHoursOnly;
  }

  /** The break, replaced as a whole. */
  @Data
  public static class BreakChange {
    /** HH:mm; with {@code breakMinutes}, or both null = no break. */
    private String breakStart;
    /** 5–180. */
    private Integer breakMinutes;
    /** 0–60; null = 0. Needs a break. */
    private Integer breakBufferMinutes;
  }

  @Data
  public static class WeeklyOffChange {
    /** YYYY-MM the new days apply from. */
    private String effectiveFrom;
    private List<DayOfWeek> days;
  }
}
