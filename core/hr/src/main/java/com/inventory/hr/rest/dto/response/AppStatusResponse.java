package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.PunchDirection;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code GET /api/v1/hr/attendance-app/me}: what the home screen shows (R4.1). The phone never works
 * out the button label itself while online; it uses {@code nextDirection} from here (R4.1a–b).
 * Mirrors {@code AppStatusResponse} in {@code attendance-protocol}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AppStatusResponse {

  /** Consent state (R9.13): the app shows the latest version first when re-consent is required. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class ConsentState {
    private int latestVersion;
    /** A newer "re-consent required" version exists than the one the worker agreed to. */
    private boolean reconsentRequired;
    /** The version the worker agreed to; null = never (should not happen for a paired phone). */
    private Integer agreedVersion;
  }

  private String employeeName;
  private String shopName;
  /** Today's attendance day, yyyy-MM-dd, Asia/Kolkata. */
  private String today;
  /** The shop's "Biometric app check-in" switch as read for this answer (R1.3). */
  private boolean biometricApp;
  /** The server would accept a punch now (location aside: it is checked on the punch). */
  private boolean canPunch;
  /** Why not, in plain words; null when {@code canPunch}. */
  private String reason;
  /**
   * IN with an even number of punches today (none included), else OUT (team-app-fixes R13.1).
   */
  private PunchDirection nextDirection;
  /** HH:mm of the first punch today; null = none. */
  private String todayIn;
  /** HH:mm of today's last check-out; null before the first one. */
  private String todayOut;
  private AppLocationSettingsResponse location;
  private ConsentState consent;
  /** Today's sessions oldest first; the last has {@code out} null while checked in. */
  private List<AttendanceSession> todaySessions;
  /** Σ complete sessions today after the break rule; null when none is complete yet. */
  private Integer todayWorkedMinutes;
  /**
   * The hours of {@code today} cross midnight (employee-shifts S6.3): until this time
   * ({@code HH:mm}) on the next calendar date the work date is still {@code today}. Null =
   * same-day hours.
   */
  private String nextMorningBefore;
}
