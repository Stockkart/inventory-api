package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceRequest;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.LeaveRequest;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.AttendanceRequestReason;
import com.inventory.hr.domain.model.enums.AttendanceRequestStatus;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.domain.repository.AttendanceRequestRepository;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.PunchRepository;
import com.inventory.hr.rest.dto.request.CreateAttendanceRequestRequest;
import com.inventory.hr.rest.dto.request.DecideAttendanceRequestRequest;
import com.inventory.hr.rest.dto.response.AttendanceRequestResponse;
import com.inventory.hr.rest.dto.response.AttendanceRequestsPageResponse;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.PayCycle;
import com.inventory.hr.utils.constants.HrMetricsConstants;
import com.inventory.hr.validation.AttendanceDayValidator;
import com.inventory.metrics.MetricsWrapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Attendance requests (team-app-requests-notices R2): a worker who could not check in with the
 * app asks a manager to mark a day (today or up to {@value #MAX_DAYS_BACK} days back) with a
 * check-in and/or check-out time and a reason. A manager with MARK_ATTENDANCE approves it, with
 * the times as asked or corrected, or rejects it with a note. Several requests may exist for the
 * same day.
 *
 * <p>Approving writes one punch per approved time with source {@link PunchSource#REQUEST} and
 * derives the day exactly as for app punches ({@link PunchDayService}), so the register shows
 * the day with source REQUEST and its own check-in/out from every punch. A day marked by
 * hand is never overwritten ({@code HR_DAY_MARKED_BY_HAND}); approved full-day leave and a
 * finalised salary month refuse too. The claim PENDING → APPROVED is one conditional update, so
 * two managers cannot both approve.
 *
 * <p>The shop's MARK_ATTENDANCE holders see a new request in the web bell; the worker sees the
 * decision in their app inbox (both through {@link HrNotificationService}).
 */
@Service
public class AttendanceRequestService {

  /** Today and the 7 days before it. */
  static final int MAX_DAYS_BACK = 7;
  static final int MAX_NOTE = 200;
  /** Own requests the app lists: the last 31 days of request dates. */
  static final int OWN_LIST_DAYS = 31;
  static final int MAX_PAGE_SIZE = 50;

  @Autowired private WorkerPairingService workerPairingService;

  @Autowired private AttendanceRequestRepository requestRepository;

  @Autowired private EmployeeRepository employeeRepository;

  @Autowired private PunchRepository punchRepository;

  @Autowired private PunchDayService punchDays;

  @Autowired private AttendanceService attendanceService;

  @Autowired private PeriodLockService periodLockService;

  @Autowired private HrSettingsService settingsService;

  @Autowired private HrPermissionGuard guard;

  @Autowired private HrNotificationService notificationService;

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private MetricsWrapper metrics;

  private Clock clock = Clock.systemUTC();

  /** Tests pin the clock. */
  void setClock(Clock clock) {
    this.clock = clock;
  }

  // ---- worker (Stockkart Team app) -----------------------------------------------------------

  /** {@code POST /hr/worker/attendance-requests}: a PENDING request for the caller's own employee. */
  public AttendanceRequestResponse create(String userId, CreateAttendanceRequestRequest body) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    if (body == null) {
      throw new ValidationException("Request details are required");
    }
    LocalDate day = requireDay(body.getDate());
    // night hours read an out earlier than the in as the next morning (employee-shifts S6.2)
    WorkDates.Reading reading = reading(mine, day);
    RequestTimes asked = body.getSessions() != null && !body.getSessions().isEmpty()
        ? sessionTimes(day, body.getSessions(), reading)
        : pairTimes(day, time(body.getCheckIn(), "Check-in"),
            time(body.getCheckOut(), "Check-out"), reading);
    if (body.getReason() == null) {
      throw new ValidationException("Choose why you could not check in");
    }
    String note = trimToNull(body.getNote());
    if (body.getReason() == AttendanceRequestReason.OTHER && note == null) {
      throw new ValidationException("Write a short reason");
    }
    if (note != null && note.length() > MAX_NOTE) {
      throw new ValidationException("The reason may have at most " + MAX_NOTE + " characters");
    }
    String shopId = mine.getShopId();
    String d = HrDateUtils.format(day);
    if (!DayStatusResolver.isEmployed(day, mine)) {
      throw new BaseException(ErrorCode.HR_EMPLOYEE_NOT_EMPLOYED,
          "You were not employed on this day");
    }
    assertOpen(userId, shopId, d);

    AttendanceRequest r = new AttendanceRequest();
    r.setShopId(shopId);
    r.setEmployeeId(mine.getId());
    r.setUserId(userId);
    r.setDate(d);
    r.setCheckIn(asked.checkIn());
    r.setCheckOut(asked.checkOut());
    r.setSessions(asked.sessions());
    r.setReason(body.getReason());
    r.setNote(note);
    r.setStatus(AttendanceRequestStatus.PENDING);
    r.setCreatedAt(Instant.now(clock));
    AttendanceRequest saved = requestRepository.insert(r);
    notificationService.notifyAttendanceRequest(shopId, null,
        HrNotificationType.ATTENDANCE_REQUESTED, saved.getId(),
        mine.getName() + " asked to mark attendance: " + dayText(d) + " " + times(saved));
    count("created");
    return toResponse(saved, mine, nextMorningBefore(reading));
  }

  /** {@code GET /hr/worker/attendance-requests}: own requests of the last 31 days, newest first. */
  public List<AttendanceRequestResponse> listOwn(String userId) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    Supplier<HrSettings> settings = settingsOnce(mine.getShopId());
    String from = HrDateUtils.format(today().minusDays(OWN_LIST_DAYS - 1));
    return requestRepository
        .findByShopIdAndEmployeeIdAndDateGreaterThanEqualOrderByDateDescCreatedAtDesc(
            mine.getShopId(), mine.getId(), from)
        .stream().map(r -> toResponse(r, mine, nextMorningBefore(mine, r.getDate(), settings)))
        .toList();
  }

  /** {@code POST /hr/worker/attendance-requests/{id}/withdraw}: an own PENDING request. */
  public AttendanceRequestResponse withdraw(String userId, String id) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    AttendanceRequest r = find(mine.getShopId(), id);
    if (!mine.getId().equals(r.getEmployeeId())) {
      throw new ResourceNotFoundException("Attendance request", "id", id);
    }
    AttendanceRequest done = claim(r, AttendanceRequestStatus.WITHDRAWN, new Update());
    count("withdrawn");
    return toResponse(done, mine, nextMorningBefore(mine, done.getDate(),
        settingsOnce(mine.getShopId())));
  }

  // ---- manager (web) -------------------------------------------------------------------------

  /**
   * {@code GET /hr/attendance-requests?status=&page=&size=} (MARK_ATTENDANCE): newest first;
   * status null = all. {@code pending} counts the shop's waiting requests for the tab badge.
   */
  public AttendanceRequestsPageResponse list(String userId, String shopId, String status,
      Integer page, Integer size) {
    guard.require(userId, shopId, HrPermission.MARK_ATTENDANCE);
    int p = page == null || page < 0 ? 0 : page;
    int s = size == null || size < 1 ? 20 : Math.min(size, MAX_PAGE_SIZE);
    Criteria c = Criteria.where("shopId").is(shopId);
    if (StringUtils.hasText(status)) {
      c = c.and("status").is(parseStatus(status));
    }
    Query count = Query.query(c);
    count.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    long total = mongoTemplate.count(count, AttendanceRequest.class);
    Query query = Query.query(c).with(Sort.by(Sort.Direction.DESC, "createdAt"))
        .skip((long) p * s).limit(s);
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    List<AttendanceRequest> found = mongoTemplate.find(query, AttendanceRequest.class);
    Query waiting = Query.query(Criteria.where("shopId").is(shopId).and("status")
        .is(AttendanceRequestStatus.PENDING));
    waiting.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    long pending = mongoTemplate.count(waiting, AttendanceRequest.class);

    Map<String, Employee> employees = employeesOf(shopId,
        found.stream().map(AttendanceRequest::getEmployeeId).collect(Collectors.toSet()));
    List<AttendanceRequestResponse> items = new ArrayList<>(found.size());
    // settings are read once, and only when someone on the page may work across midnight
    Supplier<HrSettings> settings = settingsOnce(shopId);
    for (AttendanceRequest r : found) {
      Employee e = employees.get(r.getEmployeeId());
      items.add(toResponse(r, e, nextMorningBefore(e, r.getDate(), settings)));
    }
    return new AttendanceRequestsPageResponse(items, p, s, total, pending);
  }

  /**
   * {@code POST /hr/attendance-requests/{id}/approve} (MARK_ATTENDANCE). The times default to the
   * asked ones; the body may correct them. Checks before anything is written: still PENDING, the
   * employee was employed that day, no approved full-day leave, the salary month is open, and the
   * day is not marked by hand.
   */
  public AttendanceRequestResponse approve(String userId, String shopId, String id,
      DecideAttendanceRequestRequest body) {
    guard.require(userId, shopId, HrPermission.MARK_ATTENDANCE);
    AttendanceRequest r = find(shopId, id);
    if (r.getStatus() != AttendanceRequestStatus.PENDING) {
      throw handled();
    }
    LocalDate day = HrDateUtils.parseDate(r.getDate());
    Employee found = employeeRepository.findByShopIdAndId(shopId, r.getEmployeeId())
        .orElse(null);
    WorkDates.Reading reading = reading(found, day);
    RequestTimes approved = approvedTimes(day, r, body, reading);
    String note = decisionNote(body);
    Employee employee = java.util.Optional.ofNullable(found)
        .orElseThrow(() -> new ResourceNotFoundException("Employee", "id", r.getEmployeeId()));
    if (!DayStatusResolver.isEmployed(day, employee)) {
      throw new BaseException(ErrorCode.HR_EMPLOYEE_NOT_EMPLOYED,
          ErrorCode.HR_EMPLOYEE_NOT_EMPLOYED.getMessage());
    }
    assertOpen(userId, shopId, r.getDate());
    List<LeaveRequest> leave = attendanceService.approvedLeave(shopId,
        List.of(employee.getId()), r.getDate(), r.getDate(), HrQueryRunner.SCREEN_MAX_TIME_MS);
    if (leave.stream().anyMatch(l -> !Boolean.TRUE.equals(l.getHalfDay()))) {
      throw new BaseException(ErrorCode.HR_DAY_HAS_LEAVE,
          "This day is approved leave. Cancel the leave first");
    }
    if (markedByHand(shopId, employee.getId(), r.getDate())) {
      throw new BaseException(ErrorCode.HR_DAY_MARKED_BY_HAND,
          ErrorCode.HR_DAY_MARKED_BY_HAND.getMessage());
    }

    AttendanceRequest done = claim(r, AttendanceRequestStatus.APPROVED, new Update()
        .set("approvedCheckIn", approved.checkIn())
        .set("approvedCheckOut", approved.checkOut())
        .set("approvedSessions", approved.sessions())
        .set("decisionNote", note)
        .set("decidedByUserId", userId));
    writePunches(shopId, employee, done, approved);
    notificationService.notifyAttendanceRequest(shopId, done.getUserId(),
        HrNotificationType.ATTENDANCE_REQUEST_APPROVED, done.getId(),
        "Attendance marked for " + dayText(done.getDate()) + " " + text(approved));
    count("approved");
    return toResponse(done, employee, nextMorningBefore(reading));
  }

  /** {@code POST /hr/attendance-requests/{id}/reject} (MARK_ATTENDANCE); nothing is written. */
  public AttendanceRequestResponse reject(String userId, String shopId, String id,
      DecideAttendanceRequestRequest body) {
    guard.require(userId, shopId, HrPermission.MARK_ATTENDANCE);
    AttendanceRequest r = find(shopId, id);
    String note = decisionNote(body);
    AttendanceRequest done = claim(r, AttendanceRequestStatus.REJECTED, new Update()
        .set("decisionNote", note)
        .set("decidedByUserId", userId));
    Employee employee = employeeRepository.findByShopIdAndId(shopId, done.getEmployeeId())
        .orElse(null);
    notificationService.notifyAttendanceRequest(shopId, done.getUserId(),
        HrNotificationType.ATTENDANCE_REQUEST_REJECTED, done.getId(),
        "Attendance request for " + dayText(done.getDate()) + " not approved"
            + (note != null ? ": " + note : ""));
    count("rejected");
    return toResponse(done, employee, nextMorningBefore(employee, done.getDate(),
        settingsOnce(shopId)));
  }

  // ---- writing the day -----------------------------------------------------------------------

  /**
   * One punch per approved time, then the day is derived from all of the day's punches, as after
   * an app punch (directions by order, team-app-fixes R13.1). The dedupe key {@code
   * R:<requestId>:IN|OUT} (first session) or {@code R:<requestId>:IN|OUT:<n>} (session n, from 1)
   * makes a retry write nothing twice. The request names the day the times belong to: with night
   * hours a time read as the next morning is stored on the next calendar date, and every punch
   * keeps the request's date as its work date (employee-shifts S6.2).
   */
  private void writePunches(String shopId, Employee employee, AttendanceRequest r,
      RequestTimes t) {
    String d = r.getDate();
    LocalDate day = HrDateUtils.parseDate(d);
    Instant now = Instant.now(clock);
    HrSettings settings = settingsService.effectiveSettings(shopId);
    Integer[] at = WorkDates.reading(settings, employee, day).minutes(times(t));
    if (t.sessions() == null) {
      if (t.checkIn() != null) {
        insertPunch(shopId, employee, r, day, at[0], PunchDirection.IN, "", now);
      }
      if (t.checkOut() != null) {
        insertPunch(shopId, employee, r, day, at[1], PunchDirection.OUT, "", now);
      }
    } else {
      for (int i = 0; i < t.sessions().size(); i++) {
        AttendanceSession s = t.sessions().get(i);
        String suffix = i == 0 ? "" : ":" + i;
        insertPunch(shopId, employee, r, day, at[2 * i], PunchDirection.IN, suffix, now);
        if (s.getOut() != null) {
          insertPunch(shopId, employee, r, day, at[2 * i + 1], PunchDirection.OUT, suffix, now);
        }
      }
    }
    List<Punch> punches = punchDays.punchesOf(shopId, employee.getId(), d);
    punchDays.writeDerived(shopId, employee, d, settings,
        PunchDayService.derive(punches, employee, d, settings));
  }

  /** @param minute minutes from the work date's midnight ({@link WorkDates.Reading#minutes}) */
  private void insertPunch(String shopId, Employee employee, AttendanceRequest r, LocalDate day,
      int minute, PunchDirection direction, String keySuffix, Instant now) {
    Punch p = new Punch();
    p.setShopId(shopId);
    p.setEmployeeId(employee.getId());
    p.setAt(WorkDates.instantOf(day, minute));
    // the request's day is the work date, also for a time on the next morning (S6.2)
    p.setLocalDate(HrDateUtils.format(day));
    p.setSource(PunchSource.REQUEST);
    p.setDirection(direction);
    p.setFlags(new ArrayList<>());
    p.setDedupeKey("R:" + r.getId() + ":" + direction.name() + keySuffix);
    p.setCreatedAt(now);
    try {
      punchRepository.insert(p);
    } catch (DuplicateKeyException e) {
      // written by an earlier attempt of this approval
    }
  }

  /** A stored mark made by a person (MANUAL, BULK_PRESENT or a mark from before sources). */
  private boolean markedByHand(String shopId, String employeeId, String date) {
    Query q = Query.query(Criteria.where("shopId").is(shopId).and("employeeId").is(employeeId)
        .and("date").is(date));
    q.fields().include("source");
    q.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    AttendanceDay stored = mongoTemplate.findOne(q, AttendanceDay.class);
    return stored != null && !AttendanceSource.isDerived(stored.getSource());
  }

  // ---- helpers -------------------------------------------------------------------------------

  /** PENDING → {@code to} in one conditional update; anything else is 409 already handled. */
  private AttendanceRequest claim(AttendanceRequest r, AttendanceRequestStatus to, Update update) {
    Query q = Query.query(Criteria.where("_id").is(r.getId()).and("shopId").is(r.getShopId())
        .and("status").is(AttendanceRequestStatus.PENDING));
    update.set("status", to);
    if (to != AttendanceRequestStatus.WITHDRAWN) {
      update.set("decidedAt", Instant.now(clock));
    }
    AttendanceRequest done = mongoTemplate.findAndModify(q, update,
        FindAndModifyOptions.options().returnNew(true), AttendanceRequest.class);
    if (done == null) {
      throw handled();
    }
    return done;
  }

  private AttendanceRequest find(String shopId, String id) {
    return requestRepository.findByShopIdAndId(shopId, id)
        .orElseThrow(() -> new ResourceNotFoundException("Attendance request", "id", id));
  }

  private LocalDate today() {
    return Instant.now(clock).atZone(HrDateUtils.ZONE).toLocalDate();
  }

  /** Today or up to 7 days back; never a future day. */
  private LocalDate requireDay(String date) {
    LocalDate day = HrDateUtils.parseDate(date);
    if (day == null) {
      throw new ValidationException("Pick the day");
    }
    LocalDate today = today();
    if (day.isAfter(today)) {
      throw new ValidationException("You cannot ask for a day that has not come yet");
    }
    if (day.isBefore(today.minusDays(MAX_DAYS_BACK))) {
      throw new ValidationException(
          "You can ask for today or the last " + MAX_DAYS_BACK + " days only");
    }
    return day;
  }

  private static String time(String value, String what) {
    String v = trimToNull(value);
    if (v == null) {
      return null;
    }
    if (HrDateUtils.parseTime(v) == null) {
      throw new ValidationException(what + " must be a time like 09:30");
    }
    return v;
  }

  /**
   * The times of a request: a single pair ({@code sessions} null) or several sessions with the
   * first in and last out alongside.
   */
  record RequestTimes(String checkIn, String checkOut, List<AttendanceSession> sessions) {}

  private RequestTimes pairTimes(LocalDate day, String checkIn, String checkOut,
      WorkDates.Reading reading) {
    checkTimes(day, checkIn, checkOut, reading);
    return new RequestTimes(checkIn, checkOut, null);
  }

  /** Sessions under the manual-mark rules; no time after now. */
  private RequestTimes sessionTimes(LocalDate day, List<AttendanceSession> asked,
      WorkDates.Reading reading) {
    AttendanceDayValidator.validateSessions(asked, reading);
    List<AttendanceSession> sessions = new ArrayList<>(asked.size());
    for (AttendanceSession s : asked) {
      sessions.add(new AttendanceSession(s.getIn(),
          s.getOut() == null || s.getOut().isEmpty() ? null : s.getOut()));
    }
    requireNotLater(day, reading.sessionMinutes(sessions));
    return new RequestTimes(DaySessions.firstIn(sessions), DaySessions.lastOut(sessions),
        List.copyOf(sessions));
  }

  /**
   * How the employee's times on {@code day} are read (employee-shifts S6.3). Settings are read
   * only for someone whose hours may cross midnight.
   */
  private WorkDates.Reading reading(Employee employee, LocalDate day) {
    if (!WorkDates.mayCrossMidnight(employee)) {
      return WorkDates.Reading.SAME_DAY;
    }
    return WorkDates.reading(settingsService.effectiveSettings(employee.getShopId()), employee,
        day);
  }

  /** No time later than now: a time of today, or a night shift's next morning (S6.3). */
  private void requireNotLater(LocalDate day, Integer[] minutes) {
    Instant now = Instant.now(clock);
    for (Integer m : minutes) {
      if (m != null && WorkDates.instantOf(day, m).isAfter(now)) {
        throw new ValidationException("A time today cannot be later than now");
      }
    }
  }

  /** The request's times in order: check-in, check-out, or every session's in and out. */
  private static List<String> times(RequestTimes t) {
    if (t.sessions() == null) {
      return java.util.Arrays.asList(t.checkIn(), t.checkOut());
    }
    return WorkDates.times(t.sessions());
  }

  /**
   * Approve: the body's sessions, else the body's in/out over the asked pair, else the asked
   * sessions, else the asked pair.
   */
  private RequestTimes approvedTimes(LocalDate day, AttendanceRequest r,
      DecideAttendanceRequestRequest body, WorkDates.Reading reading) {
    if (body != null && body.getSessions() != null && !body.getSessions().isEmpty()) {
      return sessionTimes(day, body.getSessions(), reading);
    }
    boolean pairSent = body != null && (body.getCheckIn() != null || body.getCheckOut() != null);
    if (!pairSent && r.getSessions() != null && !r.getSessions().isEmpty()) {
      return sessionTimes(day, r.getSessions(), reading);
    }
    String checkIn = body != null && body.getCheckIn() != null
        ? time(body.getCheckIn(), "Check-in") : r.getCheckIn();
    String checkOut = body != null && body.getCheckOut() != null
        ? time(body.getCheckOut(), "Check-out") : r.getCheckOut();
    return pairTimes(day, checkIn, checkOut, reading);
  }

  /** "(in 09:10, out 18:30)" for a pair, "(09:00–13:00, 14:00–18:00)" for sessions. */
  static String text(RequestTimes t) {
    if (t.sessions() == null) {
      return times(t.checkIn(), t.checkOut());
    }
    return text(t.sessions());
  }

  static String text(List<AttendanceSession> sessions) {
    List<String> parts = new ArrayList<>(sessions.size());
    for (AttendanceSession s : sessions) {
      parts.add(s.getIn() + "–" + (s.getOut() != null ? s.getOut() : "…"));
    }
    return "(" + String.join(", ", parts) + ")";
  }

  /**
   * At least one time; out after in (with night hours an out earlier than the in is the next
   * morning, S6.3); no time later than now (Asia/Kolkata).
   */
  private void checkTimes(LocalDate day, String checkIn, String checkOut,
      WorkDates.Reading reading) {
    if (checkIn == null && checkOut == null) {
      throw new ValidationException("Give the check-in time, the check-out time, or both");
    }
    Integer[] minutes = reading.minutes(java.util.Arrays.asList(checkIn, checkOut));
    if (checkIn != null && checkOut != null && minutes[1] <= minutes[0]) {
      throw new ValidationException("Check-out must be after check-in");
    }
    requireNotLater(day, minutes);
  }

  private void assertOpen(String userId, String shopId, String date) {
    int startDay = periodLockService.startDay(shopId);
    periodLockService.assertOpenFor(userId, shopId, List.of(PayCycle.periodOf(date, startDay)),
        startDay);
  }

  private static String decisionNote(DecideAttendanceRequestRequest body) {
    String note = body != null ? trimToNull(body.getNote()) : null;
    if (note != null && note.length() > MAX_NOTE) {
      throw new ValidationException("The note may have at most " + MAX_NOTE + " characters");
    }
    return note;
  }

  private static AttendanceRequestStatus parseStatus(String status) {
    try {
      return AttendanceRequestStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new ValidationException("status must be PENDING, APPROVED, REJECTED or WITHDRAWN");
    }
  }

  private Map<String, Employee> employeesOf(String shopId, Set<String> ids) {
    Map<String, Employee> out = new HashMap<>();
    if (ids.isEmpty()) {
      return out;
    }
    Query q = Query.query(Criteria.where("shopId").is(shopId).and("_id").in(ids));
    // the hours fields decide whether a row's day crosses midnight (employee-shifts S6.3)
    q.fields().include("code", "name", "workStart", "workEnd", "shiftChanges");
    q.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    for (Employee e : mongoTemplate.find(q, Employee.class)) {
      out.put(e.getId(), e);
    }
    return out;
  }

  private static BaseException handled() {
    return new BaseException(ErrorCode.HR_REQUEST_ALREADY_HANDLED,
        ErrorCode.HR_REQUEST_ALREADY_HANDLED.getMessage());
  }

  private static String dayText(String date) {
    return HrDateUtils.parseDate(date).format(java.time.format.DateTimeFormatter
        .ofPattern("d MMM", Locale.ENGLISH));
  }

  private static String times(AttendanceRequest r) {
    return r.getSessions() != null && !r.getSessions().isEmpty() ? text(r.getSessions())
        : times(r.getCheckIn(), r.getCheckOut());
  }

  /** "(in 09:10, out 18:30)", "(in 09:10)", "(out 18:30)". */
  static String times(String in, String out) {
    List<String> parts = new ArrayList<>();
    if (in != null) {
      parts.add("in " + in);
    }
    if (out != null) {
      parts.add("out " + out);
    }
    return "(" + String.join(", ", parts) + ")";
  }

  private void count(String result) {
    metrics.increment(HrMetricsConstants.ATTENDANCE_REQUESTS_TOTAL, 1, "module",
        HrMetricsConstants.MODULE, "result", result);
  }

  private static String trimToNull(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  /**
   * @param nextMorningBefore the morning cutoff of the request's day (employee-shifts S6.3);
   *     null for same-day hours
   */
  static AttendanceRequestResponse toResponse(AttendanceRequest r, Employee e,
      String nextMorningBefore) {
    return new AttendanceRequestResponse(r.getId(), r.getEmployeeId(),
        e != null ? e.getCode() : null, e != null ? e.getName() : null, r.getDate(),
        r.getCheckIn(), r.getCheckOut(), r.getReason(), r.getNote(), r.getStatus(),
        r.getApprovedCheckIn(), r.getApprovedCheckOut(), r.getDecisionNote(), r.getDecidedAt(),
        r.getCreatedAt(), r.getSessions(), r.getApprovedSessions(), nextMorningBefore);
  }

  /** {@code HH:mm} of a reading's morning cutoff; null for same-day hours. */
  private static String nextMorningBefore(WorkDates.Reading reading) {
    return reading.overnight() ? reading.nextMorningBefore().toString() : null;
  }

  /**
   * The morning cutoff of {@code e}'s day {@code date} (employee-shifts S6.3), so the web and the
   * app read an out earlier than the in as the next morning. The settings are asked for only for
   * someone whose hours may cross midnight.
   */
  private static String nextMorningBefore(Employee e, String date,
      Supplier<HrSettings> settings) {
    LocalDate day = HrDateUtils.parseDate(date);
    if (day == null || !WorkDates.mayCrossMidnight(e)) {
      return null;
    }
    return nextMorningBefore(WorkDates.reading(settings.get(), e, day));
  }

  /** The shop's effective settings, read on first use and at most once. */
  private Supplier<HrSettings> settingsOnce(String shopId) {
    HrSettings[] read = new HrSettings[1];
    return () -> {
      if (read[0] == null) {
        read[0] = settingsService.effectiveSettings(shopId);
      }
      return read[0];
    };
  }
}
