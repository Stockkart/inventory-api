package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchFlag;
import java.util.List;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code GET /api/v1/hr/me/check-in} (state of the button) and {@code POST} (the same after the
 * punch, plus the punch's {@code flags} and {@code distanceMetres}).
 */
@Data
@NoArgsConstructor
public class SelfCheckInResponse {
  /** Self check-in is on in HR settings. */
  private boolean enabled;
  /** The browser must send its location (location check on). */
  private boolean locationRequired;
  /** The server would accept a punch now (location aside: it is checked on the punch). */
  private boolean canCheckIn;
  /** Why not, in plain words; null when {@code canCheckIn}. */
  private String reason;
  /** HH:mm of the first counted punch today; null = none. */
  private String todayIn;
  /** HH:mm of today's last check-out; null before the first one. */
  private String todayOut;
  /** IN with an even number of counted punches today (none included), else OUT (R13.1). */
  private PunchDirection nextDirection;
  /** Counted punches today (a punch within 5 minutes of the previous one does not count). */
  private int punchCount;
  /** An odd number of counted punches and the working day is over (R4.4, R13.4). */
  private boolean missingCheckOut;
  /** Today's sessions oldest first; the last has {@code out} null while checked in. */
  private List<AttendanceSession> todaySessions;
  /** Σ complete sessions today after the break rule; null when none is complete yet. */
  private Integer todayWorkedMinutes;
  /** POST only: flags of the stored punch (FLAG mode); null on GET. */
  private List<PunchFlag> flags;
  /** POST only: whole metres from the shop when the location check is on; null otherwise. */
  private Integer distanceMetres;
}
