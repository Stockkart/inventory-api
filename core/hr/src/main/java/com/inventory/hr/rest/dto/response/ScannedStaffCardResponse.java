package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.PunchDirection;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Whose card was scanned and what the next check-in or check-out would be. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ScannedStaffCardResponse {
  private String employeeId;
  private String code;
  private String name;
  /** null = not given. */
  private String designation;
  /** What confirming does now; after a punch, what the next scan would do. */
  private PunchDirection nextDirection;
  /** Today's sessions, oldest first. */
  private List<AttendanceSession> sessions;
  /** HH:mm, Asia/Kolkata: of this read, or of the stored punch. */
  private String time;
  /** The stored punch's direction; null on a scan, which stores nothing. */
  private PunchDirection punched;
  /** Why this person cannot be checked in or out now; null = they can. */
  private String reason;
}
