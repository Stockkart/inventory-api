package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.Holiday;
import com.inventory.hr.domain.model.HrAuditEvent;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.LeaveRequest;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrAuditAction;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.LeaveRequestStatus;
import com.inventory.hr.domain.model.enums.PunchFlag;
import com.inventory.hr.rest.dto.request.MarkUnmarkedPresentRequest;
import com.inventory.hr.rest.dto.request.SaveAttendanceDaysRequest;
import com.inventory.hr.rest.dto.response.AttendanceHistoryResponse;
import com.inventory.hr.rest.dto.response.AttendanceRowResponse;
import com.inventory.hr.rest.dto.response.AuditEventResponse;
import com.inventory.hr.rest.dto.response.DailyRegisterResponse;
import com.inventory.hr.rest.dto.response.MarkUnmarkedPresentResponse;
import com.inventory.hr.rest.dto.response.MonthRegisterResponse;
import com.inventory.hr.rest.dto.response.RederiveAttendanceResponse;
import com.inventory.hr.service.HrAuditService.AuditEntry;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.PayCycle;
import com.inventory.hr.utils.constants.HrMetricsConstants;
import com.inventory.hr.validation.AttendanceDayValidator;
import com.inventory.hr.validation.LeaveRequestValidator;
import com.inventory.metrics.MetricsWrapper;
import com.mongodb.bulk.BulkWriteError;
import com.mongodb.bulk.BulkWriteResult;
import com.mongodb.bulk.BulkWriteUpsert;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.BulkOperationException;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Attendance (R5): daily and month registers, bulk save, "mark all unmarked as Present" and the
 * change history. Only marked days are stored (D2); everything else comes from {@link
 * DayStatusResolver}.
 *
 * <p>Round trips (design "Endpoint budgets"): every collection is read at most once per request,
 * with {@code $in} or a date range and a projection, never with a {@code findById} loop. Daily
 * register 7 HR queries (incl. one punch read), save 7 (+2 only when a hand-made mark is
 * cleared: punches read and re-derive), month 7, mark-unmarked 8. Screen reads carry a 3 s {@code
 * maxTimeMS}, month-wide reads 10 s; a read over its limit is 503 {@code HR_QUERY_TOO_SLOW}.
 *
 * <p>Attendance app (R7): while Biometric app check-in is on for the shop, each of these calls
 * adds exactly one {@code hr_device_pairings} read (the active pairings of the employees on the
 * page); a hand-made mark, change or clear of a paired employee's day then needs a reason, which
 * HR history records (R7.2–R7.6). With the switch off nothing here changes (R7.1).
 */
@Slf4j
@Service
public class AttendanceService {

  static final String ENTITY = "ATTENDANCE_DAY";
  /** The 90-day cap on a leave request gives the overlay query its lower bound (O9). */
  static final int LEAVE_MAX_DAYS = LeaveRequestValidator.MAX_DAYS;
  static final int HISTORY_LIMIT = 50;
  static final int DUPLICATE_KEY = 11000;

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private HrPermissionGuard guard;

  @Autowired private HrSettingsService settingsService;

  @Autowired private PeriodLockService periodLockService;

  @Autowired private HrAuditService auditService;

  @Autowired private AttendanceDayValidator validator;

  @Autowired private HrQueryRunner queryRunner;

  @Autowired private MetricsWrapper metrics;

  @Autowired private HrUserNames userNames;

  @Autowired private PunchDayService punchDays;

  @Autowired private DevicePairingService pairingService;

  @Autowired private HrNotificationService notificationService;

  // ---- daily register ------------------------------------------------------------------------

  /** Everyone employed on {@code asOf} (default today), resolved (R5.2–R5.4). */
  public DailyRegisterResponse daily(String userId, String shopId, String asOf) {
    guard.require(userId, shopId, HrPermission.VIEW_ATTENDANCE);
    LocalDate date = asOf != null ? validator.requireDate("asOf", asOf) : HrDateUtils.today();
    String d = HrDateUtils.format(date);
    return queryRunner.read("attendance_daily", () -> {
      HrSettings settings = settingsService.effectiveSettings(shopId);
      List<Employee> employees =
          employeesEmployed(shopId, d, d, null, HrQueryRunner.SCREEN_MAX_TIME_MS);
      Map<String, AttendanceDay> marks = byEmployeeDate(
          days(shopId, null, d, d, HrQueryRunner.SCREEN_MAX_TIME_MS));
      Map<String, LeaveRequest> leave = leaveByEmployeeDate(
          approvedLeave(shopId, null, d, d, HrQueryRunner.SCREEN_MAX_TIME_MS), d, d);
      Set<String> holidays = holidayDates(shopId, d, d, HrQueryRunner.SCREEN_MAX_TIME_MS);
      // finalised, or closed for the payroll review and the caller cannot run payroll
      boolean locked = !periodLockService.lockedPeriodsFor(userId, shopId,
          List.of(PayCycle.periodOf(d, PayCycle.startDay(settings))),
          PayCycle.startDay(settings)).isEmpty();
      List<String> employeeIds = employees.stream().map(Employee::getId).toList();
      Map<String, PunchDayService.DaySummary> punches = punchDays.summaryByEmployeeDate(shopId,
          employeeIds, d, HrQueryRunner.SCREEN_MAX_TIME_MS);
      Set<String> paired = pairedEmployeeIds(settings, shopId, employeeIds);
      // away-alerts L4.4: one read of the day's presence events for these employees
      Map<String, List<AwayStretches.Event>> away = PresenceEventService.eventsByEmployee(
          mongoTemplate, shopId, employeeIds, PresenceEventService.startOf(date),
          eventsEnd(employees, date, settings), HrQueryRunner.SCREEN_MAX_TIME_MS);
      Instant now = Instant.now();
      boolean today = date.equals(HrDateUtils.today());
      List<AttendanceRowResponse> rows = new ArrayList<>(employees.size());
      for (Employee e : employees) {
        String k = key(e.getId(), d);
        AttendanceDay mark = marks.get(k);
        AttendanceRowResponse row = row(e, date, mark, leave.get(k), holidays.contains(d),
            settings, locked, paired.contains(e.getId()));
        PunchDayService.DaySummary summary = punches.get(k);
        addPunches(row, summary);
        // R15.2: a day marked by hand still shows what the app recorded
        if (mark != null && !AttendanceSource.isDerived(mark.getSource()) && summary != null
            && summary.sessions() != null && !summary.sessions().isEmpty()) {
          row.setPunchSessions(summary.sessions());
        }
        // R7.7–R7.8: paired, switch on, today, and neither a punch nor a stored mark
        row.setNoPunchYet(today && paired.contains(e.getId()) && mark == null
            && (summary == null || summary.punchCount() == 0));
        addAway(row, away.get(e.getId()), summary, date, now, settings, e);
        rows.add(row);
      }
      return new DailyRegisterResponse(d, locked, rows);
    });
  }

  // ---- save ----------------------------------------------------------------------------------

  /**
   * Saves up to 500 marks in one {@code bulkWrite}, upserting by {@code (shopId, employeeId,
   * date)}. Rejects the whole call when a row's month is locked (409 {@code HR_PERIOD_LOCKED}),
   * a row falls on an approved full-day leave day (409 {@code HR_DAY_HAS_LEAVE}) or outside the
   * employee's employment (422 {@code HR_EMPLOYEE_NOT_EMPLOYED}). Unchanged rows are not
   * written. Audit (Decision 7): one {@code ATTENDANCE_BULK_SET} for the first marks of the call,
   * one {@code ATTENDANCE_SET} with before/after per changed or cleared existing mark.
   *
   * <p>R7.2–R7.6: when Biometric app check-in is on and a row's employee has an active paired
   * phone at save time, the row must carry a reason (a quick pick, or OTHER with 1–200 characters
   * of text); otherwise the whole call is refused before any write with {@code
   * "A reason is required when the employee uses the Attendance app"}. Every row saved with a
   * reason gets its own {@code ATTENDANCE_SET} entry carrying it (first marks included), with
   * {@code before} = the stored day as it was, derived values included.
   */
  public List<AttendanceRowResponse> saveDays(String userId, String shopId,
      SaveAttendanceDaysRequest request) {
    guard.require(userId, shopId, HrPermission.MARK_ATTENDANCE);
    // the time order needs each row's hours (night shifts, employee-shifts S6.5): checked below
    validator.validateSave(request, HrDateUtils.today(), true);
    List<SaveAttendanceDaysRequest.Row> rows = request.getRows();
    Set<String> employeeIds = new LinkedHashSet<>();
    TreeSet<String> dates = new TreeSet<>();
    for (SaveAttendanceDaysRequest.Row r : rows) {
      employeeIds.add(r.getEmployeeId());
      dates.add(r.getDate());
    }
    String from = dates.first();
    String to = dates.last();

    return queryRunner.read("attendance_save", () -> {
      // 1. employees of this shop only: an id from another shop is a 404, never a write
      Map<String, Employee> employees = employeesById(shopId, employeeIds);
      for (SaveAttendanceDaysRequest.Row r : rows) {
        Employee e = employees.get(r.getEmployeeId());
        if (e == null) {
          throw new ResourceNotFoundException("Employee", "id", r.getEmployeeId());
        }
        if (!DayStatusResolver.isEmployed(HrDateUtils.parseDate(r.getDate()), e)) {
          throw notEmployed(e, r.getDate());
        }
      }
      // 2. settings (hours, grace, half-day rule, weekly off, salary-month start day)
      HrSettings settings = settingsService.effectiveSettings(shopId);
      for (SaveAttendanceDaysRequest.Row r : rows) {
        AttendanceDayValidator.validateTimes(r, WorkDates.reading(settings,
            employees.get(r.getEmployeeId()), HrDateUtils.parseDate(r.getDate())));
      }
      // 2b. R7.2–R7.4: only while the biometric app is on, one pairings read; a paired
      // employee's row without a complete reason refuses the call before anything is written
      Set<String> paired = pairedEmployeeIds(settings, shopId, employeeIds);
      for (SaveAttendanceDaysRequest.Row r : rows) {
        if (paired.contains(r.getEmployeeId())
            && !AttendanceDayValidator.isCompleteReason(r.getReason(), r.getReasonText())) {
          throw new ValidationException(AttendanceDayValidator.REASON_REQUIRED);
        }
      }
      // 3. lock: one read for every salary month the rows touch
      periodLockService.assertOpenFor(userId, shopId,
          PayCycle.periodsOf(dates, PayCycle.startDay(settings)), PayCycle.startDay(settings));
      // 4. approved leave of these employees in the range
      Map<String, LeaveRequest> leave = leaveByEmployeeDate(
          approvedLeave(shopId, employeeIds, from, to, HrQueryRunner.SCREEN_MAX_TIME_MS), from,
          to);
      HolidayCache holidays = new HolidayCache(shopId, from, to);
      for (SaveAttendanceDaysRequest.Row r : rows) {
        LeaveRequest l = leave.get(key(r.getEmployeeId(), r.getDate()));
        // a full-day leave owns its working days (D4); half-day leave days take a mark for the
        // other half, and a leave range's week-offs and holidays are not leave days at all
        if (l != null && !Boolean.TRUE.equals(l.getHalfDay())
            && isLeaveWorkingDay(r.getDate(), settings, holidays)) {
          throw new BaseException(ErrorCode.HR_DAY_HAS_LEAVE,
              "Change or cancel the leave first ("
                  + employees.get(r.getEmployeeId()).getCode() + " on " + r.getDate() + ")");
        }
      }
      // 5. existing marks, for the audit "before" and to skip unchanged rows
      Map<String, AttendanceDay> existing = byEmployeeDate(
          days(shopId, employeeIds, from, to, HrQueryRunner.SCREEN_MAX_TIME_MS));

      Instant now = Instant.now();
      BulkOperations bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED,
          AttendanceDay.class);
      int writes = 0;
      List<AuditEntry> changes = new ArrayList<>();
      TreeSet<String> firstMarkDates = new TreeSet<>();
      int firstMarks = 0;
      Map<String, AttendanceDay> after = new HashMap<>();
      // cleared hand-made marks: the day is worked out from punches again afterwards (R4.6)
      List<String[]> rederive = new ArrayList<>();
      // employee-days written below, for the message to each worker
      List<String[]> written = new ArrayList<>();
      for (SaveAttendanceDaysRequest.Row r : rows) {
        String k = key(r.getEmployeeId(), r.getDate());
        AttendanceDay old = existing.get(k);
        AttendanceStatus status = validator.parseStatus(r.getStatus());
        String reason = AttendanceDayValidator.reasonLabel(r.getReason(), r.getReasonText());
        if (status == null) {
          // UNMARKED: clear a stored mark; nothing to do when none is stored
          if (old != null) {
            bulk.remove(dayKey(shopId, r.getEmployeeId(), r.getDate()));
            writes++;
            written.add(new String[] {r.getEmployeeId(), r.getDate()});
            changes.add(changeEntry(shopId, userId, r, snapshot(old), null, reason));
            if (!AttendanceSource.isDerived(old.getSource())) {
              // a cleared derived day stays cleared until the next punch
              rederive.add(new String[] {r.getEmployeeId(), r.getDate()});
            }
          }
          after.put(k, null);
          continue;
        }
        AttendanceDay day = newDay(shopId, userId, r, status, employees.get(r.getEmployeeId()),
            settings, now);
        after.put(k, day);
        if (old != null && sameMark(old, day)) {
          after.put(k, old);
          continue;
        }
        bulk.upsert(dayKey(shopId, r.getEmployeeId(), r.getDate()), markUpdate(day));
        writes++;
        written.add(new String[] {r.getEmployeeId(), r.getDate()});
        if (old == null && reason == null) {
          firstMarks++;
          firstMarkDates.add(r.getDate());
        } else {
          // a changed mark, or a first mark with a reason (R7.5): its own row, before = the stored
          // day as it was, derived values included (R7.6)
          changes.add(changeEntry(shopId, userId, r, old != null ? snapshot(old) : null,
              snapshot(day), reason));
        }
      }
      // 6. one bulkWrite for every upsert and clear
      if (writes > 0) {
        executeSave(bulk);
        metrics.increment(HrMetricsConstants.ATTENDANCE_WRITES_TOTAL, writes,
            "module", HrMetricsConstants.MODULE, "operation", "save");
      }
      // 6b. only when hand-made marks were cleared: one punches read, then derived upserts
      // (not audited: the clear is, and the punches are their own record)
      if (!rederive.isEmpty()) {
        after.putAll(punchDays.rederive(shopId, employees, rederive, settings));
      }
      // 7. one insertMany: the summary of first marks plus one row per changed existing mark
      if (firstMarks > 0) {
        changes.add(0, bulkSummary(shopId, userId, firstMarks, firstMarkDates,
            AttendanceSource.MANUAL));
      }
      auditService.recordAll(changes);
      notifyMarked(userId, shopId, employees, written, existing, after);

      List<AttendanceRowResponse> response = new ArrayList<>(rows.size());
      for (SaveAttendanceDaysRequest.Row r : rows) {
        String k = key(r.getEmployeeId(), r.getDate());
        AttendanceDay day = after.get(k);
        // a cleared day, or a mark inside a leave range, shows what it derives to, which depends
        // on whether the date is a holiday (a leave never covers a holiday)
        boolean holiday = (day == null || leave.get(k) != null) && holidays.contains(r.getDate());
        response.add(row(employees.get(r.getEmployeeId()), HrDateUtils.parseDate(r.getDate()),
            day, leave.get(k), holiday, settings, false, paired.contains(r.getEmployeeId())));
      }
      return response;
    });
  }

  /**
   * Tells each worker with a login what was marked for them: one row per worker and call, however
   * many days it covers. Left out: a day that still shows the same status and times (only the note
   * changed), the caller's own days, and people who have left.
   */
  private void notifyMarked(String userId, String shopId, Map<String, Employee> employees,
      List<String[]> written, Map<String, AttendanceDay> before,
      Map<String, AttendanceDay> after) {
    Map<String, TreeMap<String, AttendanceDay>> byLogin = new LinkedHashMap<>();
    for (String[] k : written) {
      Employee e = employees.get(k[0]);
      if (e == null || e.getUserId() == null || e.getUserId().equals(userId)
          || e.getStatus() == EmployeeStatus.EXITED) {
        continue;
      }
      AttendanceDay old = before.get(key(k[0], k[1]));
      AttendanceDay now = after.get(key(k[0], k[1]));
      if (old != null && now != null && old.getStatus() == now.getStatus()
          && DaySessions.of(old).equals(DaySessions.of(now))) {
        continue;
      }
      byLogin.computeIfAbsent(e.getUserId(), x -> new TreeMap<>()).put(k[1], now);
    }
    Map<String, String> texts = new LinkedHashMap<>();
    byLogin.forEach((login, days) -> texts.put(login,
        WorkerNotificationTexts.attendanceMarked(days)));
    if (!texts.isEmpty()) {
      notificationService.notifyWorkers(shopId, texts, HrNotificationType.ATTENDANCE_MARKED);
    }
  }

  // ---- mark all unmarked as present ----------------------------------------------------------

  /**
   * Marks every unmarked working day of the given dates Present (R5.10, R8.12). Uses an upsert
   * with only {@code $setOnInsert}: if somebody marks the same day between our read and this
   * write, the upsert matches their row and changes nothing, so a mark is never overwritten.
   *
   * <p>R7.2–R7.5: while Biometric app check-in is on, one pairings read for the employees about
   * to be marked; if any of them has an active paired phone the call needs a reason, else the
   * whole batch is refused and nothing is written. Each paired employee's inserted day then gets
   * its own {@code ATTENDANCE_SET} entry with the reason; the others share the usual summary.
   */
  public MarkUnmarkedPresentResponse markUnmarkedPresent(String userId, String shopId,
      MarkUnmarkedPresentRequest request) {
    guard.require(userId, shopId, HrPermission.MARK_ATTENDANCE);
    List<LocalDate> dates = validator.validateMarkUnmarked(request, HrDateUtils.today());
    String from = HrDateUtils.format(dates.get(0));
    String to = HrDateUtils.format(dates.get(dates.size() - 1));
    Set<String> ids = request.getEmployeeIds() == null || request.getEmployeeIds().isEmpty()
        ? null : new LinkedHashSet<>(request.getEmployeeIds());

    return queryRunner.read("attendance_mark_unmarked", () -> {
      HrSettings settings = settingsService.effectiveSettings(shopId);
      Set<String> holidays = holidayDates(shopId, from, to, HrQueryRunner.MONTH_MAX_TIME_MS);
      List<Employee> employees =
          employeesEmployed(shopId, from, to, ids, HrQueryRunner.MONTH_MAX_TIME_MS);
      periodLockService.assertOpenFor(userId, shopId, PayCycle.periodsOf(
          dates.stream().map(HrDateUtils::format).toList(), PayCycle.startDay(settings)),
          PayCycle.startDay(settings));
      Collection<String> employeeIds = employees.stream().map(Employee::getId).toList();
      if (employeeIds.isEmpty()) {
        return new MarkUnmarkedPresentResponse(0);
      }
      Map<String, LeaveRequest> leave = leaveByEmployeeDate(
          approvedLeave(shopId, employeeIds, from, to, HrQueryRunner.MONTH_MAX_TIME_MS), from,
          to);
      Set<String> marked = new HashSet<>(byEmployeeDate(
          daysKeysOnly(shopId, employeeIds, from, to)).keySet());

      Instant now = Instant.now();
      BulkOperations bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED,
          AttendanceDay.class);
      // candidate employee-days in bulk order, so an upsert index maps back to its day
      List<String[]> candidates = new ArrayList<>();
      Set<String> candidateEmployees = new LinkedHashSet<>();
      for (Employee e : employees) {
        for (LocalDate date : dates) {
          String d = HrDateUtils.format(date);
          String k = key(e.getId(), d);
          if (marked.contains(k) || !DayStatusResolver.isEmployed(date, e)
              || holidays.contains(d) || DayStatusResolver.isWeekOff(date, settings)) {
            continue;
          }
          LeaveRequest l = leave.get(k);
          if (l != null && !Boolean.TRUE.equals(l.getHalfDay())) {
            // full-day leave: the day is LEAVE, not unmarked
            continue;
          }
          bulk.upsert(dayKey(shopId, e.getId(), d), presentOnInsert(shopId, userId, e.getId(),
              d, now));
          candidates.add(new String[] {e.getId(), d});
          candidateEmployees.add(e.getId());
        }
      }
      if (candidates.isEmpty()) {
        return new MarkUnmarkedPresentResponse(0);
      }
      // R7.2–R7.4: a paired employee among those about to be marked needs the batch's reason
      Set<String> paired = pairedEmployeeIds(settings, shopId, candidateEmployees);
      String reason = AttendanceDayValidator.reasonLabel(request.getReason(),
          request.getReasonText());
      if (!paired.isEmpty() && reason == null) {
        throw new ValidationException(AttendanceDayValidator.REASON_REQUIRED);
      }
      List<Integer> insertedIndexes = executeInsertOnly(bulk);
      int inserted = insertedIndexes.size();
      if (inserted > 0) {
        metrics.increment(HrMetricsConstants.ATTENDANCE_WRITES_TOTAL, inserted,
            "module", HrMetricsConstants.MODULE, "operation", "mark_unmarked_present");
        List<AuditEntry> entries = new ArrayList<>();
        int summarised = 0;
        for (Integer index : insertedIndexes) {
          String[] day = index != null && index >= 0 && index < candidates.size()
              ? candidates.get(index) : null;
          if (day != null && paired.contains(day[0])) {
            // R7.5: one row per paired employee-day, carrying the reason
            entries.add(presentEntry(shopId, userId, day[0], day[1], reason));
          } else {
            summarised++;
          }
        }
        if (summarised > 0) {
          entries.add(0, bulkSummary(shopId, userId, summarised,
              new TreeSet<>(List.of(from, to)), AttendanceSource.BULK_PRESENT));
        }
        auditService.recordAll(entries);
        List<String[]> written = insertedIndexes.stream()
            .filter(i -> i != null && i >= 0 && i < candidates.size()).map(candidates::get).toList();
        AttendanceDay present = new AttendanceDay();
        present.setStatus(AttendanceStatus.PRESENT);
        Map<String, AttendanceDay> after = new HashMap<>();
        written.forEach(day -> after.put(key(day[0], day[1]), present));
        notifyMarked(userId, shopId, employees.stream()
            .collect(Collectors.toMap(Employee::getId, e -> e)), written, Map.of(), after);
      }
      return new MarkUnmarkedPresentResponse(inserted);
    });
  }

  // ---- month register ------------------------------------------------------------------------

  /** Employees × days of a month with totals (R5.11, R5.12); one employee when given. */
  public MonthRegisterResponse month(String userId, String shopId, String period,
      String employeeId) {
    guard.require(userId, shopId, HrPermission.VIEW_ATTENDANCE);
    Set<String> only = StringUtils.hasText(employeeId) ? Set.of(employeeId) : null;
    return monthRegister(userId, shopId, period, only, false);
  }

  /**
   * Self-service month (task 10.1, {@code GET /me/attendance}): one row, the caller's own
   * employee as found by {@code SelfServiceResolver}; no HR permission needed.
   */
  public MonthRegisterResponse monthForSelf(String shopId, Employee self, String period) {
    return monthRegister(null, shopId, period, Set.of(self.getId()), false);
  }

  /**
   * {@link #monthForSelf} for the Team app's Timesheet: the cells also carry the day's sessions and
   * whether a person marked it, from the same reads.
   */
  MonthRegisterResponse monthWithSessions(String shopId, Employee self, String period) {
    return monthRegister(null, shopId, period, Set.of(self.getId()), true);
  }

  /**
   * The register without a permission check: callers check first (reports, self-service).
   * {@code userId} decides whether a month closed for the payroll review shows as read-only; null
   * (self-service, exports) = read-only.
   */
  MonthRegisterResponse monthRegister(String userId, String shopId, String period,
      Set<String> only) {
    return monthRegister(userId, shopId, period, only, false);
  }

  private MonthRegisterResponse monthRegister(String userId, String shopId, String period,
      Set<String> only, boolean withSessions) {
    YearMonth month = validator.requirePeriod(period);
    String from = HrDateUtils.format(month.atDay(1));
    String to = HrDateUtils.format(month.atEndOfMonth());
    return queryRunner.read("attendance_month", () -> {
      HrSettings settings = settingsService.effectiveSettings(shopId);
      Set<String> holidays = holidayDates(shopId, from, to, HrQueryRunner.MONTH_MAX_TIME_MS);
      List<Employee> employees =
          employeesEmployed(shopId, from, to, only, HrQueryRunner.MONTH_MAX_TIME_MS);
      Map<String, AttendanceDay> marks = byEmployeeDate(
          days(shopId, only, from, to, HrQueryRunner.MONTH_MAX_TIME_MS));
      Map<String, LeaveRequest> leave = leaveByEmployeeDate(
          approvedLeave(shopId, only, from, to, HrQueryRunner.MONTH_MAX_TIME_MS), from, to);
      // the register stays on calendar months; a calendar month touches at most two salary
      // months (those of its first and last day), and is flagged when either is locked
      // closed for the review (payroll-cycle P2.2) only when every salary month it touches is: a
      // half-closed month stays editable and the server refuses the closed days one by one
      Set<String> touched = PayCycle.periodsOf(List.of(from, to), PayCycle.startDay(settings));
      boolean locked = !periodLockService.lockedPeriods(shopId, touched).isEmpty()
          || periodLockService.lockedPeriodsFor(userId, shopId, touched,
              PayCycle.startDay(settings)).containsAll(touched);
      // the month register shows source icons only (R8.1); punch flags (chips) are the daily
      // register's, so no hr_punches read here and cells keep to one read of hr_attendance_days
      Set<String> paired = pairedEmployeeIds(settings, shopId,
          employees.stream().map(Employee::getId).toList());
      // away-alerts L4.4: one read of the month's presence events; stretches end at the stored
      // day's check-outs, so no hr_punches read is added
      Map<String, List<AwayStretches.Event>> away = PresenceEventService.eventsByEmployee(
          mongoTemplate, shopId, only, PresenceEventService.startOf(month.atDay(1)),
          eventsEnd(employees, month.atEndOfMonth(), settings),
          HrQueryRunner.MONTH_MAX_TIME_MS);
      Instant now = Instant.now();
      MonthRegisterResponse response = new MonthRegisterResponse();
      response.setPeriod(period);
      response.setLocked(locked);
      // days after today (Asia/Kolkata) are not Unmarked yet: flagged and left out of the count
      LocalDate today = HrDateUtils.today();
      List<LocalDate> days = new ArrayList<>();
      for (LocalDate d = month.atDay(1); !d.isAfter(month.atEndOfMonth()); d = d.plusDays(1)) {
        days.add(d);
        response.getDates().add(HrDateUtils.format(d));
      }
      for (Employee e : employees) {
        MonthRegisterResponse.Row row = new MonthRegisterResponse.Row();
        row.setEmployeeId(e.getId());
        row.setCode(e.getCode());
        row.setName(e.getName());
        row.setMarkReasonRequired(paired.contains(e.getId()));
        MonthRegisterResponse.Totals totals = new MonthRegisterResponse.Totals();
        for (LocalDate date : days) {
          String d = HrDateUtils.format(date);
          String k = key(e.getId(), d);
          DayStatusResolver.Resolution r = DayStatusResolver.resolve(date, e, marks.get(k),
              leave.get(k), holidays.contains(d), settings);
          boolean future = date.isAfter(today);
          MonthRegisterResponse.Cell cell = new MonthRegisterResponse.Cell(r.status(),
              r.late() ? Boolean.TRUE : null, r.halfDayLeave() ? Boolean.TRUE : null,
              r.otherHalf(), future ? Boolean.TRUE : null);
          cell.setWorkedMinutes(r.workedMinutes());
          cell.setLateFromBreak(r.lateFromBreak() ? Boolean.TRUE : null);
          AttendanceDay mark = marks.get(k);
          if (awayFromShop(away.get(e.getId()), mark, date, now, settings, e)) {
            cell.setAwayFromShop(Boolean.TRUE);
          }
          if (mark != null && showsMark(r)) {
            // MANUAL (or a mark stored without a source) is left out to keep cells small
            cell.setMarkSource(mark.getSource() == AttendanceSource.MANUAL ? null
                : mark.getSource());
            if (PunchDayService.missingCheckOut(mark, e, settings)) {
              cell.setMissingCheckOut(Boolean.TRUE);
            }
            if (withSessions) {
              cell.setSessions(DaySessions.of(mark));
              cell.setMarkedByHand(AttendanceSource.isDerived(mark.getSource()) ? null
                  : Boolean.TRUE);
            }
          }
          row.getCells().add(cell);
          addToTotals(totals, r, future);
        }
        row.setTotals(totals);
        response.getRows().add(row);
      }
      return response;
    });
  }

  // ---- re-derive a salary month --------------------------------------------------------------

  /**
   * {@code POST /attendance/rederive?period=} (MARK_ATTENDANCE; team-app-fixes R16.2): every day
   * of the salary month that was worked out from punches is worked out again by today's rules
   * (sessions, break), so the owner can bring a month onto the new hours before finalising it.
   * Refused with 409 {@code HR_PERIOD_LOCKED} for a finalised month, and with {@code
   * HR_PERIOD_CLOSED} for a month closed for the review unless the caller may run payroll.
   * Hand-made marks are never changed and no day is created ({@link
   * PunchDayService#rederiveRange}). Audited as one {@code ATTENDANCE_REDERIVED} row.
   */
  public RederiveAttendanceResponse rederive(String userId, String shopId, String period) {
    guard.require(userId, shopId, HrPermission.MARK_ATTENDANCE);
    YearMonth month = validator.requirePeriod(period);
    String p = month.toString();
    return queryRunner.read("attendance_rederive", () -> {
      HrSettings settings = settingsService.effectiveSettings(shopId);
      int startDay = PayCycle.startDay(settings);
      periodLockService.assertOpenFor(userId, shopId, List.of(p), startDay);
      PayCycle.Range range = PayCycle.range(month, startDay);
      String from = HrDateUtils.format(range.from());
      String to = HrDateUtils.format(range.to());
      Map<String, Employee> employees = new HashMap<>();
      for (Employee e : employeesEmployed(shopId, from, to, null,
          HrQueryRunner.MONTH_MAX_TIME_MS)) {
        employees.put(e.getId(), e);
      }
      PunchDayService.RederiveResult result = punchDays.rederiveRange(shopId, employees, from,
          to, settings, HrQueryRunner.MONTH_MAX_TIME_MS);
      if (result.updated() > 0) {
        metrics.increment(HrMetricsConstants.ATTENDANCE_WRITES_TOTAL, result.updated(),
            "module", HrMetricsConstants.MODULE, "operation", "rederive");
      }
      Map<String, Object> after = new LinkedHashMap<>();
      after.put("from", from);
      after.put("to", to);
      after.put("updated", result.updated());
      after.put("unchanged", result.unchanged());
      after.put("handMarked", result.handMarked());
      after.put("skipped", result.skipped());
      auditService.record(new AuditEntry(shopId, userId, HrAuditAction.ATTENDANCE_REDERIVED,
          ENTITY, null, null, null, p, null, after, null));
      return new RederiveAttendanceResponse(p, from, to, result.updated(), result.unchanged(),
          result.handMarked(), result.skipped());
    });
  }

  // ---- history -------------------------------------------------------------------------------

  /** Who marked the day and every later change, newest first (R5.15). */
  public AttendanceHistoryResponse history(String userId, String shopId, String employeeId,
      String date) {
    guard.require(userId, shopId, HrPermission.MARK_ATTENDANCE);
    if (!StringUtils.hasText(employeeId)) {
      throw new ValidationException("employeeId is required");
    }
    validator.requireDate("date", date);
    return queryRunner.read("attendance_history", () -> {
      Query employeeQuery = Query.query(Criteria.where("shopId").is(shopId).and("_id")
          .is(employeeId));
      // the hours and shifts only: the drawer names the shift used that day (S4.4)
      employeeQuery.fields().include("workStart", "workEnd", "shiftChanges");
      employeeQuery.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      Employee employee = mongoTemplate.findOne(employeeQuery, Employee.class);
      if (employee == null) {
        throw new ResourceNotFoundException("Employee", "id", employeeId);
      }
      AttendanceDay day = mongoTemplate.findOne(dayKey(shopId, employeeId, date)
          .maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS), AttendanceDay.class);
      Query events = Query.query(Criteria.where("shopId").is(shopId).and("entityType").is(ENTITY)
          .and("employeeId").is(employeeId).and("date").is(date))
          .with(Sort.by(Sort.Direction.DESC, "at")).limit(HISTORY_LIMIT);
      events.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      List<HrAuditEvent> found = mongoTemplate.find(events, HrAuditEvent.class);
      // one batched name lookup for the first marker and every actor (frontend gap a)
      List<String> actors = new ArrayList<>();
      found.forEach(ev -> actors.add(ev.getActorUserId()));
      if (day != null) {
        actors.add(day.getMarkedByUserId());
      }
      Map<String, String> names = userNames.namesOf(actors);
      List<AuditEventResponse> rows = found.stream()
          .map(ev -> new AuditEventResponse(ev.getAction(), ev.getActorUserId(),
              names.get(ev.getActorUserId()), ev.getAt(), ev.getBefore(), ev.getAfter(),
              ev.getReason()))
          .toList();
      AttendanceHistoryResponse response = new AttendanceHistoryResponse(employeeId, date,
          day != null ? day.getStatus() : null, day != null ? day.getSource() : null,
          day != null ? day.getMarkedAt() : null, day != null ? day.getMarkedByUserId() : null,
          day != null ? names.get(day.getMarkedByUserId()) : null, rows, null);
      if (employee.getShiftChanges() != null && !employee.getShiftChanges().isEmpty()) {
        // a settings read only for someone ever given a shift
        WorkHours.DayHours hours = WorkHours.forDay(settingsService.effectiveSettings(shopId),
            employee, HrDateUtils.parseDate(date));
        response.setShiftName(hours.source() == WorkHours.Source.SHIFT ? hours.shiftName()
            : null);
      }
      return response;
    });
  }

  // ---- reads (each one round trip) -----------------------------------------------------------

  /**
   * Employees employed at some point in {@code [from, to]}: joined on or before {@code to} (or no
   * join date) and not exited before {@code from}. Only the fields the resolver and the register
   * use; pay and payment fields stay in the database.
   */
  List<Employee> employeesEmployed(String shopId, String from, String to, Set<String> ids,
      long maxTimeMs) {
    List<Criteria> and = new ArrayList<>();
    and.add(Criteria.where("shopId").is(shopId));
    if (ids != null) {
      and.add(Criteria.where("_id").in(ids));
    }
    and.add(new Criteria().orOperator(Criteria.where("joinDate").is(null),
        Criteria.where("joinDate").lte(to)));
    and.add(new Criteria().orOperator(Criteria.where("exitDate").is(null),
        Criteria.where("exitDate").gte(from)));
    Query query = Query.query(new Criteria().andOperator(and.toArray(new Criteria[0])))
        .with(Sort.by(Sort.Direction.ASC, "name"));
    employeeFields(query);
    query.maxTimeMsec(maxTimeMs).cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    return mongoTemplate.find(query, Employee.class);
  }

  private Map<String, Employee> employeesById(String shopId, Collection<String> ids) {
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("_id").in(ids));
    employeeFields(query);
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS)
        .cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    Map<String, Employee> byId = new HashMap<>();
    for (Employee e : mongoTemplate.find(query, Employee.class)) {
      byId.put(e.getId(), e);
    }
    return byId;
  }

  private static void employeeFields(Query query) {
    query.fields().include("code", "name", "designation", "joinDate", "exitDate", "createdAt",
        "workStart", "workEnd", "breakStart", "breakMinutes", "breakBufferMinutes", "status",
        "shiftChanges", "userId");
  }

  private List<AttendanceDay> days(String shopId, Collection<String> employeeIds, String from,
      String to, long maxTimeMs) {
    Query query = Query.query(dayRange(shopId, employeeIds, from, to));
    query.fields().include("employeeId", "date", "status", "inTime", "outTime", "sessions",
        "workedMinutes", "autoHalfDay", "source", "note", "markedAt", "markedByUserId",
        "punchCount");
    query.maxTimeMsec(maxTimeMs).cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    return mongoTemplate.find(query, AttendanceDay.class);
  }

  private List<AttendanceDay> daysKeysOnly(String shopId, Collection<String> employeeIds,
      String from, String to) {
    Query query = Query.query(dayRange(shopId, employeeIds, from, to));
    query.fields().include("employeeId", "date");
    query.maxTimeMsec(HrQueryRunner.MONTH_MAX_TIME_MS)
        .cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    return mongoTemplate.find(query, AttendanceDay.class);
  }

  private static Criteria dayRange(String shopId, Collection<String> employeeIds, String from,
      String to) {
    Criteria c = Criteria.where("shopId").is(shopId);
    if (employeeIds != null) {
      c = c.and("employeeId").in(employeeIds);
    }
    return c.and("date").gte(from).lte(to);
  }

  /**
   * Approved leave overlapping {@code [from, to]}. A request is at most 90 days long, so its
   * {@code fromDate} lies in {@code [from − 89, to]}: that bound lets the {@code (shopId, status,
   * fromDate)} index do the work instead of scanning the shop's whole leave history.
   */
  List<LeaveRequest> approvedLeave(String shopId, Collection<String> employeeIds, String from,
      String to, long maxTimeMs) {
    String lowest = HrDateUtils.format(HrDateUtils.parseDate(from).minusDays(LEAVE_MAX_DAYS - 1));
    // a cancellation waiting for a decision is still approved leave (team-app-fixes R8.2)
    Criteria c = Criteria.where("shopId").is(shopId).and("status")
        .in(LeaveRequestStatus.TAKEN).and("fromDate").gte(lowest).lte(to)
        .and("toDate").gte(from);
    if (employeeIds != null) {
      c = c.and("employeeId").in(employeeIds);
    }
    Query query = Query.query(c);
    query.fields().include("employeeId", "leaveTypeId", "fromDate", "toDate", "halfDay");
    query.maxTimeMsec(maxTimeMs).cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    return mongoTemplate.find(query, LeaveRequest.class);
  }

  Set<String> holidayDates(String shopId, String from, String to, long maxTimeMs) {
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("date").gte(from).lte(to));
    query.fields().include("date");
    query.maxTimeMsec(maxTimeMs).cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    Set<String> dates = new HashSet<>();
    for (Holiday h : mongoTemplate.find(query, Holiday.class)) {
      dates.add(h.getDate());
    }
    return dates;
  }

  /**
   * Holidays read only when a save needs them (a full-day leave row, or a cleared row), so the
   * usual save stays at its 7 queries.
   */
  private final class HolidayCache {
    private final String shopId;
    private final String from;
    private final String to;
    private Set<String> dates;

    HolidayCache(String shopId, String from, String to) {
      this.shopId = shopId;
      this.from = from;
      this.to = to;
    }

    boolean contains(String date) {
      if (dates == null) {
        dates = holidayDates(shopId, from, to, HrQueryRunner.SCREEN_MAX_TIME_MS);
      }
      return dates.contains(date);
    }
  }

  private static boolean isLeaveWorkingDay(String date, HrSettings settings,
      HolidayCache holidays) {
    // week-off first: it needs no read
    return !DayStatusResolver.isWeekOff(HrDateUtils.parseDate(date), settings)
        && !holidays.contains(date);
  }

  // ---- writes --------------------------------------------------------------------------------

  private static Query dayKey(String shopId, String employeeId, String date) {
    return Query.query(Criteria.where("shopId").is(shopId).and("employeeId").is(employeeId)
        .and("date").is(date));
  }

  /**
   * The hand-made day of one row. With {@code sessions} the in-time is the first in and the
   * out-time the last out (team-app-fixes R13.6); a single in/out pair is stored as one session.
   * Worked minutes follow the break rule of the employee (else the shop).
   */
  private static AttendanceDay newDay(String shopId, String userId,
      SaveAttendanceDaysRequest.Row r, AttendanceStatus status, Employee employee,
      HrSettings settings, Instant now) {
    AttendanceDay day = new AttendanceDay();
    day.setShopId(shopId);
    day.setEmployeeId(r.getEmployeeId());
    day.setDate(r.getDate());
    day.setPeriod(HrDateUtils.periodOf(r.getDate()));
    if (r.getSessions() != null && !r.getSessions().isEmpty()) {
      List<AttendanceSession> sessions = new ArrayList<>(r.getSessions().size());
      for (AttendanceSession s : r.getSessions()) {
        sessions.add(new AttendanceSession(s.getIn(), blankToNull(s.getOut())));
      }
      day.setSessions(sessions);
      day.setInTime(DaySessions.firstIn(sessions));
      day.setOutTime(DaySessions.lastOut(sessions));
    } else {
      day.setInTime(blankToNull(r.getInTime()));
      day.setOutTime(blankToNull(r.getOutTime()));
      day.setSessions(day.getInTime() != null
          ? new ArrayList<>(List.of(new AttendanceSession(day.getInTime(), day.getOutTime())))
          : null);
    }
    LocalDate date = HrDateUtils.parseDate(day.getDate());
    day.setWorkedMinutes(DaySessions.worked(DaySessions.of(day),
        DaySessions.BreakRule.of(employee, settings, date),
        WorkDates.reading(settings, employee, date)).workedMinutes());
    boolean auto = DayStatusResolver.isAutoHalfDay(status, day.getWorkedMinutes(), settings);
    // R2.5: a Present day with too few hours is stored as a half day, flagged as automatic
    day.setStatus(auto ? AttendanceStatus.HALF_DAY : status);
    day.setAutoHalfDay(auto ? Boolean.TRUE : null);
    day.setSource(AttendanceSource.MANUAL);
    day.setNote(blankToNull(r.getNote() != null ? r.getNote().trim() : null));
    day.setMarkedAt(now);
    day.setMarkedByUserId(userId);
    return day;
  }

  /** Full mark on update; the key fields only on insert. */
  private static Update markUpdate(AttendanceDay day) {
    return new Update()
        .set("status", day.getStatus())
        .set("inTime", day.getInTime())
        .set("outTime", day.getOutTime())
        .set("sessions", day.getSessions())
        .set("workedMinutes", day.getWorkedMinutes())
        .set("autoHalfDay", day.getAutoHalfDay())
        .set("source", day.getSource())
        .set("note", day.getNote())
        .set("period", day.getPeriod())
        .set("markedAt", day.getMarkedAt())
        .set("markedByUserId", day.getMarkedByUserId())
        // a hand-made mark replacing a self check-in day carries no punch fields (R4.5)
        .unset("punchCount")
        .unset("missingCheckOut")
        .setOnInsert("shopId", day.getShopId())
        .setOnInsert("employeeId", day.getEmployeeId())
        .setOnInsert("date", day.getDate());
  }

  /** Every field under {@code $setOnInsert}: an existing day is matched and left untouched. */
  private static Update presentOnInsert(String shopId, String userId, String employeeId,
      String date, Instant now) {
    return new Update()
        .setOnInsert("shopId", shopId)
        .setOnInsert("employeeId", employeeId)
        .setOnInsert("date", date)
        .setOnInsert("period", HrDateUtils.periodOf(date))
        .setOnInsert("status", AttendanceStatus.PRESENT)
        .setOnInsert("source", AttendanceSource.BULK_PRESENT)
        .setOnInsert("markedAt", now)
        .setOnInsert("markedByUserId", userId);
  }

  /** A duplicate key here means a concurrent save inserted the same day first: ask to reload. */
  private static void executeSave(BulkOperations bulk) {
    try {
      bulk.execute();
    } catch (BulkOperationException e) {
      if (e.getErrors().stream().allMatch(err -> err.getCode() == DUPLICATE_KEY)) {
        throw new BaseException(ErrorCode.HR_CONCURRENT_UPDATE,
            ErrorCode.HR_CONCURRENT_UPDATE.getMessage());
      }
      throw e;
    }
  }

  /**
   * Runs an insert-only bulk and returns the bulk indexes of the days it inserted. Two concurrent
   * calls can both try to insert the same day; the unique index makes the loser fail with a
   * duplicate key, which here only means "somebody else marked it", so those errors are dropped.
   */
  private static List<Integer> executeInsertOnly(BulkOperations bulk) {
    try {
      return upsertIndexes(bulk.execute());
    } catch (BulkOperationException e) {
      for (BulkWriteError error : e.getErrors()) {
        if (error.getCode() != DUPLICATE_KEY) {
          throw e;
        }
      }
      return upsertIndexes(e.getResult());
    }
  }

  private static List<Integer> upsertIndexes(BulkWriteResult result) {
    if (result == null || result.getUpserts() == null) {
      return List.of();
    }
    List<Integer> indexes = new ArrayList<>(result.getUpserts().size());
    for (BulkWriteUpsert upsert : result.getUpserts()) {
      indexes.add(upsert != null ? upsert.getIndex() : null);
    }
    return indexes;
  }

  private static boolean sameMark(AttendanceDay old, AttendanceDay now) {
    // saving over a derived day makes it a hand-made mark (R4.5), even with equal values
    return !AttendanceSource.isDerived(old.getSource())
        && old.getStatus() == now.getStatus()
        && Objects.equals(old.getInTime(), now.getInTime())
        && Objects.equals(old.getOutTime(), now.getOutTime())
        && Objects.equals(DaySessions.of(old), DaySessions.of(now))
        && Objects.equals(old.getNote(), now.getNote());
  }

  private static Map<String, Object> snapshot(AttendanceDay day) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("status", String.valueOf(day.getStatus()));
    m.put("inTime", day.getInTime());
    m.put("outTime", day.getOutTime());
    List<AttendanceSession> sessions = DaySessions.of(day);
    if (sessions.size() > 1) {
      // one session is already the in/out pair above
      m.put("sessions", sessions.stream()
          .map(s -> s.getIn() + "-" + (s.getOut() != null ? s.getOut() : "")).toList());
    }
    m.put("note", day.getNote());
    m.put("source", day.getSource() != null ? day.getSource().name() : null);
    return m;
  }

  private static AuditEntry changeEntry(String shopId, String userId,
      SaveAttendanceDaysRequest.Row r, Map<String, Object> before, Map<String, Object> after,
      String reason) {
    return new AuditEntry(shopId, userId, HrAuditAction.ATTENDANCE_SET, ENTITY, null,
        r.getEmployeeId(), r.getDate(), HrDateUtils.periodOf(r.getDate()), before, after, reason);
  }

  /** One "marked Present by hand, with a reason" row of a mark-unmarked call (R7.5). */
  private static AuditEntry presentEntry(String shopId, String userId, String employeeId,
      String date, String reason) {
    Map<String, Object> after = new LinkedHashMap<>();
    after.put("status", AttendanceStatus.PRESENT.name());
    after.put("inTime", null);
    after.put("outTime", null);
    after.put("note", null);
    after.put("source", AttendanceSource.BULK_PRESENT.name());
    return new AuditEntry(shopId, userId, HrAuditAction.ATTENDANCE_SET, ENTITY, null, employeeId,
        date, HrDateUtils.periodOf(date), null, after, reason);
  }

  /** One summary row for the first marks of a call: how many and which date range (R5.15). */
  private static AuditEntry bulkSummary(String shopId, String userId, int count,
      TreeSet<String> dates, AttendanceSource source) {
    Map<String, Object> after = new LinkedHashMap<>();
    after.put("count", count);
    after.put("from", dates.first());
    after.put("to", dates.last());
    after.put("source", source.name());
    String period = HrDateUtils.periodOf(dates.first());
    return new AuditEntry(shopId, userId, HrAuditAction.ATTENDANCE_BULK_SET, ENTITY, null, null,
        null, period, null, after, null);
  }

  // ---- mapping -------------------------------------------------------------------------------

  private static AttendanceRowResponse row(Employee e, LocalDate date, AttendanceDay mark,
      LeaveRequest leave, boolean holiday, HrSettings settings, boolean locked,
      boolean markReasonRequired) {
    DayStatusResolver.Resolution r =
        DayStatusResolver.resolve(date, e, mark, leave, holiday, settings);
    AttendanceRowResponse row = new AttendanceRowResponse();
    row.setEmployeeId(e.getId());
    row.setCode(e.getCode());
    row.setName(e.getName());
    row.setDesignation(e.getDesignation());
    row.setDate(HrDateUtils.format(date));
    row.setStatus(r.status());
    row.setSource(r.source());
    row.setHalfDayLeave(r.halfDayLeave());
    row.setOtherHalf(r.otherHalf());
    row.setLeaveRequestId(r.leaveRequestId());
    row.setLate(r.late());
    row.setLateFromBreak(r.lateFromBreak());
    row.setBreakDeductedMinutes(r.breakDeductedMinutes());
    row.setWorkedMinutes(r.workedMinutes());
    row.setOvertimeMinutes(r.overtimeMinutes());
    row.setAutoHalfDay(r.autoHalfDay());
    // the stored mark is shown only when it is what the day shows (a full-day leave hides it)
    if (mark != null && showsMark(r)) {
      row.setInTime(mark.getInTime());
      row.setOutTime(mark.getOutTime());
      row.setSessions(DaySessions.of(mark));
      row.setNote(mark.getNote());
      row.setMarkedAt(mark.getMarkedAt());
      row.setMarkedByUserId(mark.getMarkedByUserId());
      row.setMarkSource(mark.getSource() != null ? mark.getSource() : AttendanceSource.MANUAL);
      row.setMissingCheckOut(PunchDayService.missingCheckOut(mark, e, settings));
    }
    WorkDates.Reading reading = WorkDates.reading(settings, e, date);
    row.setNextMorningBefore(reading.overnight() ? reading.nextMorningBefore().toString() : null);
    row.setLocked(locked);
    row.setMarkReasonRequired(markReasonRequired);
    return row;
  }

  /** The resolved day shows the stored mark (not hidden by a full-day leave). */
  private static boolean showsMark(DayStatusResolver.Resolution r) {
    return r.source() == DayStatusResolver.Source.MARK || r.halfDayLeave();
  }

  /**
   * Away stretches of the day from its punches (away-alerts L4.4). Display only: worked minutes,
   * half-day and pay never read them.
   */
  static void addAway(AttendanceRowResponse row, List<AwayStretches.Event> events,
      PunchDayService.DaySummary summary, LocalDate date, Instant now, HrSettings settings,
      Employee e) {
    if (events == null || events.isEmpty() || summary == null) {
      return;
    }
    List<AwayStretches.Stretch> counting = AwayStretches.counting(events,
        AwayStretches.sessionsOfTimes(summary.punchTimes()), date, now,
        PresenceEventService.rule(settings, e, date));
    for (AwayStretches.Stretch s : counting) {
      row.getAwaySessions().add(new AttendanceRowResponse.AwaySession(s.fromText(), s.toText()));
    }
    row.setAwayMinutes(AwayStretches.totalMinutes(counting));
  }

  /** The month cell's flag: a counting stretch within the stored day's sessions. */
  static boolean awayFromShop(List<AwayStretches.Event> events, AttendanceDay mark,
      LocalDate date, Instant now, HrSettings settings, Employee e) {
    if (events == null || events.isEmpty() || mark == null) {
      return false;
    }
    return !AwayStretches.counting(events, AwayStretches.sessionsOfDay(DaySessions.of(mark), date,
        WorkDates.reading(settings, e, date)), date, now, PresenceEventService.rule(settings, e,
        date)).isEmpty();
  }

  /**
   * Where a presence-events read for days up to {@code last} ends: the midnight after it, or
   * later when someone's hours that day cross midnight and end on the next morning
   * (employee-shifts S6.4). No read: the employees and settings already loaded.
   */
  static Instant eventsEnd(List<Employee> employees, LocalDate last, HrSettings settings) {
    Instant end = PresenceEventService.startOf(last.plusDays(1));
    for (Employee e : employees) {
      if (!WorkDates.mayCrossMidnight(e)) {
        continue;
      }
      Instant over = WorkDates.dayOver(last, WorkHours.forDay(settings, e, last));
      if (over.isAfter(end)) {
        end = over;
      }
    }
    return end;
  }

  /** Chips and the earliest punch's source from the day's punches (R8.1–R8.4). */
  private static void addPunches(AttendanceRowResponse row, PunchDayService.DaySummary summary) {
    if (summary == null) {
      return;
    }
    Set<PunchFlag> flags = summary.flags();
    if (flags != null && !flags.isEmpty()) {
      row.setFlags(new ArrayList<>(flags));
    }
    row.setPunchSource(summary.primarySource());
  }

  // ---- attendance app (R7) -------------------------------------------------------------------

  /** R7.1: the switch as the shop has it; off when never saved. */
  static boolean biometricAppOn(HrSettings settings) {
    return settings != null && settings.getAttendanceCapture() != null
        && Boolean.TRUE.equals(settings.getAttendanceCapture().getBiometricApp());
  }

  /**
   * The employees among {@code employeeIds} with an active paired phone: one {@code
   * hr_device_pairings} read, and only while Biometric app check-in is on (R7.1: with the switch
   * off a paired phone changes nothing on the register, so nothing is read).
   */
  private Set<String> pairedEmployeeIds(HrSettings settings, String shopId,
      Collection<String> employeeIds) {
    if (!biometricAppOn(settings) || employeeIds == null || employeeIds.isEmpty()) {
      return Collections.emptySet();
    }
    return pairingService.activePairingsByEmployee(shopId, employeeIds).keySet();
  }

  /**
   * Adds one day to the totals. A {@code future} day (after today) that resolves to Unmarked, or
   * the unmarked other half of a future half-day leave, is not counted as Unmarked: the day has
   * not happened yet.
   */
  static void addToTotals(MonthRegisterResponse.Totals t, DayStatusResolver.Resolution r,
      boolean future) {
    BigDecimal half = LeaveDayCounter.HALF;
    switch (r.status()) {
      case PRESENT -> t.setPresent(t.getPresent().add(BigDecimal.ONE));
      case HALF_DAY -> t.setHalfDays(t.getHalfDays() + 1);
      case ABSENT -> t.setAbsent(t.getAbsent().add(BigDecimal.ONE));
      case WEEK_OFF -> t.setWeekOff(t.getWeekOff().add(BigDecimal.ONE));
      case HOLIDAY -> t.setHoliday(t.getHoliday().add(BigDecimal.ONE));
      case UNMARKED -> {
        if (!future) {
          t.setUnmarked(t.getUnmarked().add(BigDecimal.ONE));
        }
      }
      case LEAVE -> {
        t.setLeave(t.getLeave().add(r.leaveDays()));
        if (r.halfDayLeave() && r.otherHalf() != null) {
          switch (r.otherHalf()) {
            case PRESENT -> t.setPresent(t.getPresent().add(half));
            case ABSENT -> t.setAbsent(t.getAbsent().add(half));
            case WEEK_OFF -> t.setWeekOff(t.getWeekOff().add(half));
            case HOLIDAY -> t.setHoliday(t.getHoliday().add(half));
            default -> {
              if (!future) {
                t.setUnmarked(t.getUnmarked().add(half));
              }
            }
          }
        }
      }
      case NOT_EMPLOYED -> {
        // outside employment: not part of the totals
      }
    }
    if (r.late()) {
      t.setLateDays(t.getLateDays() + 1);
    }
    if (r.lateFromBreak()) {
      t.setLateFromBreakDays(t.getLateFromBreakDays() + 1);
    }
    if (r.workedMinutes() != null) {
      t.setWorkedMinutes(t.getWorkedMinutes() + r.workedMinutes());
    }
    t.setOvertimeMinutes(t.getOvertimeMinutes() + r.overtimeMinutes());
  }

  // ---- helpers -------------------------------------------------------------------------------

  static String key(String employeeId, String date) {
    return employeeId + "|" + date;
  }

  private static Map<String, AttendanceDay> byEmployeeDate(List<AttendanceDay> days) {
    Map<String, AttendanceDay> map = new HashMap<>();
    for (AttendanceDay d : days) {
      map.put(key(d.getEmployeeId(), d.getDate()), d);
    }
    return map;
  }

  /**
   * Leave per employee and date within {@code [from, to]}. Approved requests of one employee
   * never overlap (checked on create), so a date has at most one.
   */
  static Map<String, LeaveRequest> leaveByEmployeeDate(List<LeaveRequest> requests, String from,
      String to) {
    Map<String, LeaveRequest> map = new HashMap<>();
    LocalDate lo = HrDateUtils.parseDate(from);
    LocalDate hi = HrDateUtils.parseDate(to);
    for (LeaveRequest l : requests) {
      LocalDate start = HrDateUtils.parseDate(l.getFromDate());
      LocalDate end = HrDateUtils.parseDate(l.getToDate());
      if (start == null || end == null) {
        continue;
      }
      for (LocalDate d = start.isBefore(lo) ? lo : start; !d.isAfter(end) && !d.isAfter(hi);
          d = d.plusDays(1)) {
        map.putIfAbsent(key(l.getEmployeeId(), HrDateUtils.format(d)), l);
      }
    }
    return map;
  }

  private static BaseException notEmployed(Employee e, String date) {
    return new BaseException(ErrorCode.HR_EMPLOYEE_NOT_EMPLOYED,
        e.getCode() + " was not employed on " + date);
  }

  private static String blankToNull(String value) {
    return StringUtils.hasText(value) ? value : null;
  }

}
