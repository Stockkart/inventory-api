package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.DevicePairing;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.PresenceEvent;
import com.inventory.hr.domain.model.enums.PresenceEventKind;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.PresenceEventRepository;
import com.inventory.hr.rest.dto.request.PresenceEventsRequest;
import com.inventory.hr.rest.dto.response.PresenceEventsResponse;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.constants.HrMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Away alerts events from the Attendance app (away-alerts L4.1) and the away stretches the
 * registers show (L4.4).
 *
 * <p>{@link #record}: rate limit (the punch limit, on its own key) → shapes (400) → for each event,
 * kept only when the shop has Away alerts in force, the employee is not left out of them and was
 * checked in at the event's time; the others are answered as {@code ignored}. A resend of an id
 * the shop already has is a {@code duplicate} (unique {@code (shopId, eventId)}). The shop and the
 * employee are the pairing's, never the body's; the request carries no punch signature (the
 * envelope already proves the phone), and no coordinates (L6.1).
 */
@Slf4j
@Service
public class PresenceEventService {

  /** Most events in one request ({@code MAX_PRESENCE_EVENTS} in the protocol). */
  public static final int MAX_EVENTS = 20;

  static final int MAX_EVENT_ID_LENGTH = 64;

  /** A UUID or any id of letters, digits and dashes; at most 64 characters. */
  private static final Pattern EVENT_ID = Pattern.compile("[0-9A-Za-z_-]{1," + MAX_EVENT_ID_LENGTH
      + "}");

  @Autowired private HrSettingsService settingsService;

  @Autowired private EmployeeRepository employeeRepository;

  @Autowired private PunchDayService punchDays;

  @Autowired private PresenceEventRepository repository;

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private AppRateLimiter rateLimiter;

  @Autowired private MetricsWrapper metrics;

  private Clock clock = Clock.systemUTC();

  /** Tests pin the clock. */
  void setClock(Clock clock) {
    this.clock = clock;
  }

  /** A checked event, its time decided. */
  record Checked(String eventId, PresenceEventKind kind, Instant phoneTime, Instant at,
      Integer distanceMetres, Integer accuracyMetres, boolean mock) {}

  /** {@code POST /attendance-app/presence-events}. */
  public PresenceEventsResponse record(DevicePairing pairing, PresenceEventsRequest request) {
    Objects.requireNonNull(pairing, "pairing");
    if (!rateLimiter.tryAcquirePresence(pairing.getId())) {
      throw new BaseException(ErrorCode.HR_TOO_MANY_ATTEMPTS,
          ErrorCode.HR_TOO_MANY_ATTEMPTS.getMessage());
    }
    // whole seconds, taken once, like a punch
    Instant now = Instant.ofEpochSecond(Instant.now(clock).getEpochSecond());
    List<Checked> events = validate(request, now);
    String shopId = pairing.getShopId();

    HrSettings settings = settingsService.effectiveSettings(shopId);
    HrSettings.AttendanceCapture capture = settings != null ? settings.getAttendanceCapture()
        : null;
    Employee employee = employeeRepository.findByShopIdAndId(shopId, pairing.getEmployeeId())
        .orElseThrow(() -> new ResourceNotFoundException("Employee", "id",
            pairing.getEmployeeId()));
    if (!HrSettingsService.awayAlertsActive(capture)
        || Boolean.TRUE.equals(employee.getAwayAlertsExempt())) {
      count("ignored", events.size());
      return new PresenceEventsResponse(0, 0, events.size());
    }

    int stored = 0;
    int duplicates = 0;
    int ignored = 0;
    Map<String, List<Punch>> punchesByDay = new HashMap<>();
    for (Checked e : events) {
      String day = HrDateUtils.format(e.at().atZone(HrDateUtils.ZONE).toLocalDate());
      List<Punch> punches = punchesByDay.computeIfAbsent(day,
          d -> punchDays.punchesOf(shopId, employee.getId(), d));
      if (!AwayStretches.checkedInAt(punches, e.at())) {
        ignored++;
        continue;
      }
      PresenceEvent doc = new PresenceEvent();
      doc.setShopId(shopId);
      doc.setEmployeeId(employee.getId());
      doc.setPairingId(pairing.getId());
      doc.setEventId(e.eventId());
      doc.setKind(e.kind());
      doc.setAt(e.at());
      doc.setPhoneTime(e.phoneTime());
      doc.setReceivedAt(now);
      doc.setDistanceMetres(e.distanceMetres());
      doc.setAccuracyMetres(e.accuracyMetres());
      doc.setMock(e.mock() ? Boolean.TRUE : null);
      try {
        repository.insert(doc);
        stored++;
      } catch (DuplicateKeyException dup) {
        duplicates++;
      }
    }
    count("stored", stored);
    count("duplicate", duplicates);
    count("ignored", ignored);
    return new PresenceEventsResponse(stored, duplicates, ignored);
  }

  /**
   * Field shapes (400), and each event's time: the phone's when it is at most 24 h old and at most
   * 5 min ahead of the server (the offline punch window, R6.11–R6.12), else the server's.
   */
  static List<Checked> validate(PresenceEventsRequest request, Instant now) {
    if (request == null || request.getEvents() == null || request.getEvents().isEmpty()) {
      throw new ValidationException("Send at least one event");
    }
    if (request.getEvents().size() > MAX_EVENTS) {
      throw new ValidationException("Send at most " + MAX_EVENTS + " events at a time");
    }
    List<Checked> out = new ArrayList<>(request.getEvents().size());
    for (PresenceEventsRequest.Event e : request.getEvents()) {
      if (e == null) {
        throw new ValidationException("An event is empty");
      }
      if (!StringUtils.hasText(e.getEventId())) {
        throw new ValidationException("eventId is required");
      }
      if (!EVENT_ID.matcher(e.getEventId()).matches()) {
        throw new ValidationException("eventId must be a UUID of at most "
            + MAX_EVENT_ID_LENGTH + " characters");
      }
      PresenceEventKind kind;
      try {
        kind = e.getKind() != null ? PresenceEventKind.valueOf(e.getKind()) : null;
      } catch (IllegalArgumentException bad) {
        kind = null;
      }
      if (kind == null) {
        throw new ValidationException("kind must be LEFT or RETURNED");
      }
      Instant phoneTime;
      try {
        phoneTime = StringUtils.hasText(e.getPhoneTime()) ? Instant.parse(e.getPhoneTime()) : null;
      } catch (DateTimeParseException bad) {
        phoneTime = null;
      }
      if (phoneTime == null) {
        throw new ValidationException("phoneTime must be a time like 2026-12-29T08:35:00Z");
      }
      if (e.getDistanceMetres() != null && e.getDistanceMetres() < 0) {
        throw new ValidationException("The distance sent is not valid");
      }
      if (e.getAccuracyMetres() != null && e.getAccuracyMetres() < 0) {
        throw new ValidationException("The location accuracy sent is not valid");
      }
      out.add(new Checked(e.getEventId(), kind, phoneTime, atFor(phoneTime, now),
          e.getDistanceMetres(), e.getAccuracyMetres(), Boolean.TRUE.equals(e.getMock())));
    }
    return out;
  }

  /** The phone's time within the punch window, else {@code now}. */
  static Instant atFor(Instant phoneTime, Instant now) {
    boolean ahead = phoneTime.isAfter(now.plus(AppPunchService.CLOCK_AHEAD_MAX));
    boolean old = phoneTime.isBefore(now.minus(AppPunchService.OFFLINE_MAX_AGE));
    return ahead || old ? now : phoneTime;
  }

  // ---- registers ----------------------------------------------------------------------------

  /**
   * One read of the shop's events with {@code from <= at < to}, for the given employees (null =
   * every employee), grouped by employee, on {@code (shopId, employeeId, at)}.
   */
  public static Map<String, List<AwayStretches.Event>> eventsByEmployee(
      MongoTemplate mongoTemplate, String shopId, Collection<String> employeeIds, Instant from,
      Instant to, long maxTimeMs) {
    Map<String, List<AwayStretches.Event>> byEmployee = new HashMap<>();
    if (employeeIds != null && employeeIds.isEmpty()) {
      return byEmployee;
    }
    Criteria c = Criteria.where("shopId").is(shopId);
    if (employeeIds != null) {
      c = c.and("employeeId").in(employeeIds);
    }
    c = c.and("at").gte(from).lt(to);
    Query query = Query.query(c).with(Sort.by("at"));
    query.fields().include("employeeId", "eventId", "kind", "at");
    query.maxTimeMsec(maxTimeMs).cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    List<PresenceEvent> found = mongoTemplate.find(query, PresenceEvent.class);
    for (PresenceEvent p : found != null ? found : List.<PresenceEvent>of()) {
      byEmployee.computeIfAbsent(p.getEmployeeId(), x -> new ArrayList<>()).add(event(p));
    }
    return byEmployee;
  }

  static AwayStretches.Event event(PresenceEvent p) {
    return new AwayStretches.Event(p.getEventId(), p.getKind(), p.getAt());
  }

  /** The counting rule for an employee: the shop's Away alerts, the employee's (else shop) hours. */
  public static AwayStretches.Rule rule(HrSettings settings, Employee employee) {
    HrSettings.AttendanceCapture capture = settings != null ? settings.getAttendanceCapture()
        : null;
    HrSettings.AwayAlerts away = HrSettingsService.awayAlertsWithDefaults(
        capture != null ? capture.getAwayAlerts() : null);
    boolean own = employee != null && employee.getWorkStart() != null
        && employee.getWorkEnd() != null;
    LocalTime start = HrDateUtils.parseTime(own ? employee.getWorkStart()
        : settings != null ? settings.getWorkStart() : null);
    LocalTime end = HrDateUtils.parseTime(own ? employee.getWorkEnd()
        : settings != null ? settings.getWorkEnd() : null);
    return new AwayStretches.Rule(away.getAwayAfterMinutes(), away.getWorkHoursOnly(), start,
        end);
  }

  /** Start (inclusive) and end (exclusive) instants of the days {@code from..to}, Asia/Kolkata. */
  public static Instant startOf(LocalDate day) {
    return day.atStartOfDay(HrDateUtils.ZONE).toInstant();
  }

  private void count(String result, int n) {
    if (n > 0) {
      metrics.increment(HrMetricsConstants.PRESENCE_EVENTS_TOTAL, n, "module",
          HrMetricsConstants.MODULE, HrMetricsConstants.TAG_RESULT, result);
    }
  }
}
