package com.inventory.hr.service;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayrollCycleEvent;
import com.inventory.hr.domain.model.PayrollRun;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.PayrollCycleEventKind;
import com.inventory.hr.domain.model.enums.PayrollRunStatus;
import com.inventory.hr.domain.repository.HrSettingsRepository;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.PayCycle;
import com.inventory.hr.utils.constants.HrMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Payroll-cycle reminders (payroll-cycle P3), in the in-app HR inbox; push is a later spec.
 *
 * <p>Every half hour, from 09:00 Asia/Kolkata, for each shop with an ACTIVE employee:
 *
 * <ul>
 *   <li><b>Closing soon</b>: from {@code lockReminderDays} before the current cycle's last day up
 *       to that day (0 = off): one approver row (APPROVE_LEAVE / MARK_ATTENDANCE) and one row per
 *       linked worker.
 *   <li><b>Review open</b>: after the previous cycle closed, within its review window, not
 *       finalised: one approver row (RUN_PAYROLL).
 *   <li><b>Review overdue</b>: after the review window, not finalised: one approver row.
 * </ul>
 *
 * <p>Review reminders go only to shops that have run payroll before (any run), so a shop that
 * keeps attendance without payroll is not nagged. Each reminder is sent once per shop, cycle and
 * kind: the job first inserts a {@link PayrollCycleEvent} (unique shopId, period, kind) and only
 * the insert that wins writes the rows, so two instances, restarts and a later tick in the same
 * window send nothing twice. Holds no state; listed in the handbook's {@code IN_MEMORY_STATE.md}.
 */
@Slf4j
@Component
public class PayrollCycleJob {

  /** Reminders wait for the shop's morning. */
  static final LocalTime SEND_FROM = LocalTime.of(9, 0);

  private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH);
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private HrSettingsRepository settingsRepository;

  @Autowired private HrNotificationService notificationService;

  @Autowired private MetricsWrapper metrics;

  @Value("${hr.payroll-cycle.enabled:true}")
  private boolean enabled = true;

  private Clock clock = Clock.system(HrDateUtils.ZONE);

  /** Tests pin the clock. */
  void setClock(Clock clock) {
    this.clock = clock;
  }

  @Scheduled(fixedDelayString = "${hr.payroll-cycle.interval-ms:1800000}",
      initialDelayString = "${hr.payroll-cycle.initial-delay-ms:60000}")
  public void run() {
    if (!enabled) {
      return;
    }
    try {
      int sent = runOnce();
      if (sent > 0) {
        log.info("[hr-payroll-cycle] sent {} reminder(s)", sent);
      }
    } catch (RuntimeException e) {
      log.error("[hr-payroll-cycle] reminder run failed: {}", e.getMessage(), e);
    }
  }

  /** One pass over every shop; the number of reminders sent. */
  int runOnce() {
    ZonedDateTime now = ZonedDateTime.now(clock.withZone(HrDateUtils.ZONE));
    if (now.toLocalTime().isBefore(SEND_FROM)) {
      return 0;
    }
    LocalDate today = now.toLocalDate();
    int sent = 0;
    for (String shopId : shopsWithActiveEmployees()) {
      try {
        sent += remind(shopId, today);
      } catch (RuntimeException e) {
        log.warn("[hr-payroll-cycle] shop {} skipped: {}", shopId, e.getMessage());
      }
    }
    return sent;
  }

  int remind(String shopId, LocalDate today) {
    HrSettings settings = settingsRepository.findByShopId(shopId).orElse(null);
    int startDay = PayCycle.startDay(settings);
    int remindDays = PayCycle.lockReminderDays(settings);
    int reviewDays = PayCycle.reviewDays(settings);
    int sent = 0;

    // the cycle running today: closing soon
    YearMonth current = PayCycle.periodOf(today, startDay);
    PayCycle.Range now = PayCycle.range(current, startDay);
    if (remindDays > 0 && !today.isBefore(now.to().minusDays(remindDays))
        && !today.isAfter(now.to()) && claim(shopId, current, PayrollCycleEventKind.CLOSING_SOON)) {
      String month = current.format(MONTH);
      String closes = now.to().format(DAY);
      notificationService.notifyCycleApprovers(shopId, HrNotificationType.ATTENDANCE_CLOSING_SOON,
          "Attendance for " + month + " closes at the end of " + closes
              + ". Approve leave and mark attendance before then.");
      notificationService.notifyWorkers(shopId, linkedWorkers(shopId),
          HrNotificationType.LEAVE_DEADLINE_SOON,
          "Ask for any leave for " + month + " before the end of " + closes + ".");
      count(PayrollCycleEventKind.CLOSING_SOON);
      sent++;
    }

    // the cycle before it: in review, then overdue (shops that run payroll, not finalised)
    YearMonth previous = current.minusMonths(1);
    PayCycle.Range prev = PayCycle.range(previous, startDay);
    LocalDate reviewBy = prev.to().plusDays(reviewDays);
    if (!today.isAfter(prev.to()) || !runsPayroll(shopId) || finalised(shopId, previous)) {
      return sent;
    }
    String month = previous.format(MONTH);
    if (!today.isAfter(reviewBy)) {
      if (claim(shopId, previous, PayrollCycleEventKind.REVIEW_OPEN)) {
        notificationService.notifyCycleApprovers(shopId, HrNotificationType.PAYROLL_REVIEW_OPEN,
            month + " payroll is ready to review. Submit it by " + reviewBy.format(DAY) + ".");
        count(PayrollCycleEventKind.REVIEW_OPEN);
        sent++;
      }
    } else if (claim(shopId, previous, PayrollCycleEventKind.REVIEW_OVERDUE)) {
      notificationService.notifyCycleApprovers(shopId, HrNotificationType.PAYROLL_REVIEW_OVERDUE,
          month + " payroll is past its review date (" + reviewBy.format(DAY)
              + "). Check it and submit.");
      count(PayrollCycleEventKind.REVIEW_OVERDUE);
      sent++;
    }
    return sent;
  }

  /** True for the one caller whose marker insert wins; false when it was already sent. */
  private boolean claim(String shopId, YearMonth period, PayrollCycleEventKind kind) {
    try {
      mongoTemplate.insert(new PayrollCycleEvent(null, shopId, period.toString(), kind,
          Instant.now(clock)));
      return true;
    } catch (DuplicateKeyException e) {
      return false;
    }
  }

  private List<String> shopsWithActiveEmployees() {
    return mongoTemplate.findDistinct(
        Query.query(Criteria.where("status").is(EmployeeStatus.ACTIVE)), "shopId", Employee.class,
        String.class).stream().filter(Objects::nonNull).toList();
  }

  private List<String> linkedWorkers(String shopId) {
    Query q = Query.query(Criteria.where("shopId").is(shopId).and("status")
        .is(EmployeeStatus.ACTIVE).and("userId").type(2));
    q.fields().include("userId");
    return mongoTemplate.find(q, Employee.class).stream().map(Employee::getUserId).toList();
  }

  private boolean runsPayroll(String shopId) {
    return mongoTemplate.exists(Query.query(Criteria.where("shopId").is(shopId)),
        PayrollRun.class);
  }

  private boolean finalised(String shopId, YearMonth period) {
    return mongoTemplate.exists(Query.query(Criteria.where("shopId").is(shopId).and("period")
        .is(period.toString()).and("status").is(PayrollRunStatus.FINALISED)), PayrollRun.class);
  }

  private void count(PayrollCycleEventKind kind) {
    metrics.increment(HrMetricsConstants.PAYROLL_REMINDERS_TOTAL, 1, "module",
        HrMetricsConstants.MODULE, "kind", kind.name().toLowerCase(Locale.ROOT));
  }
}
