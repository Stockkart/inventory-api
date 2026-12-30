package com.inventory.hr.service;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PresenceEvent;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.PresenceEventKind;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.PresenceEventRepository;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.constants.HrMetricsConstants;
import com.inventory.hr.validation.HrSettingsValidator;
import com.inventory.metrics.MetricsWrapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Away alerts (away-alerts L4.3). Every minute: the LEFT events not yet alerted whose stretch is
 * still open (no RETURNED, no check-out, same day; a night shift's day runs to its end on the
 * next morning, employee-shifts S6.4) and has just reached the shop's {@code
 * awayAfterMinutes} (and, with "only during work hours", overlaps the employee's hours) raise, once
 * per stretch, {@code PRESENCE_AWAY} to the people who mark attendance and {@code
 * PRESENCE_AWAY_SELF} to the worker's own login, each when the shop's settings say so.
 *
 * <p>Once only: before writing a row the job sets the event's {@code notifiedAt} with a conditional
 * update ({@code notifiedAt: null}); only the update that wins writes the rows, so two instances,
 * restarts and a later tick never alert twice. A LEFT whose stretch has ended (back, checked out,
 * or the day over) without alerting, or that is not the start of a stretch, is marked {@code
 * settledAt} so later ticks no longer read it. No pay effect and no automatic check-out (D6). Holds no state; the job's
 * row belongs in the handbook's {@code IN_MEMORY_STATE.md}.
 */
@Slf4j
@Component
public class PresenceAwayJob {

  /** Most candidate events read in one tick; the rest wait for the next minute. */
  static final int BATCH = 500;

  /** A stretch can only be open on the day it started, so older LEFT events are never read. */
  static final Duration WINDOW = Duration.ofHours(24);

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private HrSettingsService settingsService;

  @Autowired private EmployeeRepository employeeRepository;

  @Autowired private PunchDayService punchDays;

  @Autowired private PresenceEventRepository eventRepository;

  @Autowired private HrNotificationService notificationService;

  @Autowired private MetricsWrapper metrics;

  @Value("${hr.presence-away.enabled:true}")
  private boolean enabled = true;

  private Clock clock = Clock.systemUTC();

  /** Tests pin the clock. */
  void setClock(Clock clock) {
    this.clock = clock;
  }

  @Scheduled(fixedDelayString = "${hr.presence-away.interval-ms:60000}",
      initialDelayString = "${hr.presence-away.initial-delay-ms:60000}")
  public void run() {
    if (!enabled) {
      return;
    }
    try {
      int sent = runOnce();
      if (sent > 0) {
        log.info("[hr-presence-away] raised {} away alert(s)", sent);
      }
    } catch (RuntimeException e) {
      log.error("[hr-presence-away] run failed: {}", e.getMessage(), e);
    }
  }

  /** One pass at the clock's time; the number of stretches alerted. */
  int runOnce() {
    return alertDue(Instant.now(clock));
  }

  /** One pass as of {@code now}; the number of stretches alerted. Public for the ITs. */
  public int alertDue(Instant now) {
    // the partial index's predicates, repeated exactly, and its key range
    Query query = Query.query(Criteria.where("kind").is(PresenceEventKind.LEFT.name())
        .and("notifiedAt").is(null)
        .and("settledAt").is(null)
        .and("at").gte(now.minus(WINDOW))
        .lte(now.minus(Duration.ofMinutes(HrSettingsValidator.MIN_AWAY_AFTER_MINUTES))))
        .with(Sort.by("at")).limit(BATCH);
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    Map<String, List<PresenceEvent>> byShop = new LinkedHashMap<>();
    for (PresenceEvent e : mongoTemplate.find(query, PresenceEvent.class)) {
      byShop.computeIfAbsent(e.getShopId(), x -> new ArrayList<>()).add(e);
    }
    int sent = 0;
    for (Map.Entry<String, List<PresenceEvent>> shop : byShop.entrySet()) {
      try {
        sent += shop(shop.getKey(), shop.getValue(), now);
      } catch (RuntimeException e) {
        log.warn("[hr-presence-away] shop {} skipped: {}", shop.getKey(), e.getMessage());
      }
    }
    return sent;
  }

  private int shop(String shopId, List<PresenceEvent> candidates, Instant now) {
    HrSettings settings = settingsService.effectiveSettings(shopId);
    HrSettings.AttendanceCapture capture = settings.getAttendanceCapture();
    if (!HrSettingsService.awayAlertsActive(capture)) {
      // nothing is watched while Away alerts are off; these never alert
      candidates.forEach(c -> settle(c.getId(), now));
      return 0;
    }
    HrSettings.AwayAlerts away = HrSettingsService.awayAlertsWithDefaults(capture.getAwayAlerts());
    Map<String, Optional<Employee>> employees = new LinkedHashMap<>();
    int sent = 0;
    for (PresenceEvent candidate : candidates) {
      Employee employee = employees.computeIfAbsent(candidate.getEmployeeId(),
          id -> employeeRepository.findByShopIdAndId(shopId, id)).orElse(null);
      if (employee == null || Boolean.TRUE.equals(employee.getAwayAlertsExempt())) {
        settle(candidate.getId(), now);
        continue;
      }
      // the work date of the LEFT: a night shift's 02:00 belongs to the day it started (S6.2)
      LocalDate day = WorkDates.workDate(candidate.getAt(), settings, employee);
      AwayStretches.Rule rule = PresenceEventService.rule(settings, employee, day);
      AwayStretches.Stretch stretch = stretchOf(shopId, employee, candidate, day, now, rule);
      if (stretch == null || !stretch.open()) {
        // ended without an alert, or a LEFT inside another stretch: it never will
        settle(candidate.getId(), now);
        continue;
      }
      if (!AwayStretches.counts(stretch, day, rule)) {
        // still away, not long enough yet (or not yet in work hours): look again next minute
        continue;
      }
      if (!claim(candidate.getId(), now)) {
        // another instance (or an earlier tick) alerted this stretch
        continue;
      }
      String time = stretch.fromText();
      if (away.getNotifyApprovers()) {
        notificationService.notifyPresenceAway(shopId, HrNotificationType.PRESENCE_AWAY, null,
            WorkerNotificationTexts.presenceAway(employee.getName(), time));
      }
      if (away.getNotifyWorker() && employee.getUserId() != null) {
        notificationService.notifyPresenceAway(shopId, HrNotificationType.PRESENCE_AWAY_SELF,
            employee.getUserId(), WorkerNotificationTexts.presenceAwaySelf(time));
      }
      metrics.increment(HrMetricsConstants.PRESENCE_ALERTS_TOTAL, 1, "module",
          HrMetricsConstants.MODULE);
      sent++;
    }
    return sent;
  }

  /** The stretch the candidate starts; null when it starts none. */
  private AwayStretches.Stretch stretchOf(String shopId, Employee employee,
      PresenceEvent candidate, LocalDate day, Instant now, AwayStretches.Rule rule) {
    // the day ends at midnight, or at a night shift's end on the next morning (S6.4)
    Instant dayEnd = AwayStretches.dayEnd(day, rule);
    List<AwayStretches.Event> events = new ArrayList<>();
    for (PresenceEvent e : eventRepository.findRange(shopId, employee.getId(),
        PresenceEventService.startOf(day), dayEnd)) {
      events.add(PresenceEventService.event(e));
    }
    List<AwayStretches.Session> sessions = AwayStretches.sessionsOfPunches(
        punchDays.punchesOf(shopId, employee.getId(), HrDateUtils.format(day)));
    for (AwayStretches.Stretch s : AwayStretches.of(events, sessions, day, now, dayEnd)) {
      if (candidate.getEventId().equals(s.leftId())) {
        return s;
      }
    }
    return null;
  }

  /** Marks a candidate that will never alert. */
  void settle(String id, Instant now) {
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(id).and("notifiedAt").is(null)),
        new Update().set("settledAt", now), PresenceEvent.class);
  }

  /** Sets {@code notifiedAt} when still unset; true for the one caller that set it. */
  boolean claim(String id, Instant now) {
    return mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(id).and("notifiedAt").is(null)),
        new Update().set("notifiedAt", now), PresenceEvent.class).getModifiedCount() == 1;
  }
}
