package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchFlag;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code POST /api/v1/hr/attendance-app/punches}: what the confirmation screen shows after a stored
 * punch (R4.7–R4.8). Mirrors {@code AppPunchResponse} in {@code attendance-protocol}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AppPunchResponse {

  /** How the server answered this send. */
  public enum Outcome {
    /** Stored now; it counts for the day. */
    STORED,
    /** The same punch id was already stored with the same content: the stored result (R5.10). */
    REPLAYED
  }

  private Outcome outcome;
  /**
   * Decided by the server from the punch's place among the day's punches (team-app-fixes R13.1:
   * 1st, 3rd, … IN; 2nd, 4th, … OUT); any phone-sent direction is ignored.
   */
  private PunchDirection direction;
  /** Server time for an online punch, the phone's time for an offline one (R4.4, R6.9). */
  private Instant at;
  /** HH:mm of {@code at}, Asia/Kolkata. */
  private String atLocal;
  private List<PunchFlag> flags;
  /**
   * Always false: every punch counts (team-app-fixes R13.1). Kept so app versions that still
   * read it see a counted punch.
   */
  private boolean duplicate;
  /** HH:mm of the first punch of the punch's day; null = none. */
  private String todayIn;
  /** HH:mm of the last check-out of the punch's day; null before the first one. */
  private String todayOut;
  /** IN when the punch's day has an even number of punches (none included), else OUT. */
  private PunchDirection nextDirection;
  /** The day's sessions oldest first; the last has {@code out} null while checked in. */
  private List<AttendanceSession> todaySessions;
  /** Σ complete sessions after the break rule; null when no session is complete yet. */
  private Integer todayWorkedMinutes;
}
