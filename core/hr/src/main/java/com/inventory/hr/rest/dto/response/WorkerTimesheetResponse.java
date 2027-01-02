package com.inventory.hr.rest.dto.response;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.DayStatus;
import com.inventory.hr.domain.model.enums.PunchFlag;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** {@code GET /worker/attendance}: the caller's own month as the shop's register has it. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class WorkerTimesheetResponse {
  /** YYYY-MM. */
  private String period;
  private MonthRegisterResponse.Totals totals = new MonthRegisterResponse.Totals();
  /** Every day of the month in order; empty when the caller was not employed in it. */
  private List<Day> days = new ArrayList<>();

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Day {
    /** yyyy-MM-dd. */
    private String date;
    private DayStatus status;
    /** Half-day leave: {@code status} is LEAVE and this is the other half; else null. */
    private DayStatus otherHalf;
    /** After today (Asia/Kolkata). */
    private boolean future;
    private boolean late;
    private boolean missingCheckOut;
    /** A person marked the day; it is not worked out from check-ins. */
    private boolean markedByHand;
    /** Oldest first; empty without times. */
    private List<AttendanceSession> sessions;
    /** After the break rule; null without complete times. */
    private Integer workedMinutes;
    /** Flags of the day's check-ins and check-outs, without repeats. */
    private List<PunchFlag> flags;
  }
}
