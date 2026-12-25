package com.inventory.hr.service.payroll;

import static com.inventory.hr.service.payroll.PayrollTestFixtures.employee;
import static com.inventory.hr.service.payroll.PayrollTestFixtures.leaveTypes;
import static com.inventory.hr.service.payroll.PayrollTestFixtures.mark;
import static com.inventory.hr.service.payroll.PayrollTestFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.domain.model.enums.PerDayBasis;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Half-day and overtime from the summed sessions and the break rule (team-app-fixes R13.5,
 * R14.2): the calculator itself is unchanged, it reads the worked minutes the resolver works out.
 */
class PayrollCalculatorSessionsTest {

  private static final YearMonth APRIL = YearMonth.of(2025, 4);
  private static final String DAY = "2025-04-01";

  private static AttendanceDay withSessions(String... times) {
    AttendanceDay d = mark("1", DAY, AttendanceStatus.PRESENT, times[0],
        times[times.length - 1]);
    List<AttendanceSession> sessions = new ArrayList<>();
    for (int i = 0; i < times.length; i += 2) {
      sessions.add(new AttendanceSession(times[i], times[i + 1]));
    }
    d.setSessions(sessions);
    return d;
  }

  private static PayrollLine line(HrSettings s, AttendanceDay day) {
    Employee ravi = employee("1", PayType.MONTHLY, "30000", "2024-04-01", null);
    PayrollInput in = new PayrollInput(APRIL, s, Set.of(), leaveTypes(), List.of(
        new PayrollInput.EmployeeInput(ravi, Map.of(DAY, day), Map.of(), List.of(), null,
            List.of())));
    return PayrollCalculator.calculate(in, in.employees().get(0)).line();
  }

  @Test
  void overtimeCountsOnlyTheSessions() {
    // 08:00–14:00 + 14:30–21:30 = 780 minutes against a 720-minute day (09:00–21:00); the
    // first-to-last span (810) would have paid 90
    PayrollLine line = line(settings(PerDayBasis.CALENDAR_DAYS, true),
        withSessions("08:00", "14:00", "14:30", "21:30"));

    assertEquals(60, line.getOvertimeMinutes());
  }

  @Test
  void aShortDayBySessionsIsAHalfDay() {
    // 09:00–10:30 + 15:00–16:45 = 195 minutes, under the 4-hour rule; first-to-last is 465
    PayrollLine line = line(settings(PerDayBasis.CALENDAR_DAYS, false),
        withSessions("09:00", "10:30", "15:00", "16:45"));

    assertEquals(1, line.getDayCounts().getHalfDays());
  }

  @Test
  void theBreakComesOffTheHoursOvertimeIsPaidOn() {
    HrSettings s = settings(PerDayBasis.CALENDAR_DAYS, true);
    s.setBreakStart("13:00");
    s.setBreakMinutes(45);
    s.setBreakBufferMinutes(10);

    // no punch-out for lunch: 09:00–22:00 = 780 − 45 = 735, overtime 15
    assertEquals(15, line(s, withSessions("09:00", "22:00")).getOvertimeMinutes());
    // out for lunch: 09:00–13:00 + 13:45–22:15 = 240 + 510 = 750, overtime 30
    assertEquals(30, line(s, withSessions("09:00", "13:00", "13:45", "22:15"))
        .getOvertimeMinutes());
  }

  @Test
  void aDayStoredBeforeSessionsIsPaidAsOneSession() {
    // in/out only, as every day was stored before sessions: 09:00–23:00 = 120 overtime
    PayrollLine line = line(settings(PerDayBasis.CALENDAR_DAYS, true),
        mark("1", DAY, AttendanceStatus.PRESENT, "09:00", "23:00"));

    assertEquals(120, line.getOvertimeMinutes());
  }
}
