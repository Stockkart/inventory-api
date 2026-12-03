package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayrollRun;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.PayrollRunStatus;
import com.inventory.hr.domain.repository.HrSettingsRepository;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.PayCycle;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * Locked-month check for HR writes (R5.14, R6.12): a month whose payroll run is FINALISING or
 * FINALISED rejects attendance, leave approve/record/cancel, holiday, weekly-off and
 * salary-revision changes with 409 {@code HR_PERIOD_LOCKED}. REOPENING counts as locked too: a
 * reopen that finds paid lines goes back to FINALISED, so a write that slipped in meanwhile would
 * land in a finalised month.
 *
 * <p>Periods are salary months ({@link PayCycle}): a date is locked when it falls in a locked
 * run's cycle: callers map dates with {@code PayCycle.periodsOf(dates, startDay(shopId))} (or the
 * start day of the settings they already read). Using the current start day is exact because the
 * start day cannot change while any run is FINALISING, FINALISED or REOPENING ({@code
 * HrSettingsService}), so every locked run was made with the current start day.
 *
 * <p>Ordering: callers check the lock before they write. A finalise that claims the run between
 * the check and the write is caught by the finalise recheck of {@code markedAt} / {@code
 * decidedAt} after its {@code claimedAt} (design "payroll finalise", task 8.5).
 *
 * <p>Closed months (payroll-cycle P2): once a pay cycle's last day has passed (Asia/Kolkata), its
 * attendance and leave are in the payroll review. The month-data writers (marks, leave, attendance
 * requests) call the {@code For} variants, which refuse a closed month with 409 {@code
 * HR_PERIOD_CLOSED} unless the caller holds RUN_PAYROLL. Holidays, weekly off and salary
 * revisions keep the finalised-only check.
 */
@Service
public class PeriodLockService {

  static final List<PayrollRunStatus> LOCKED =
      List.of(PayrollRunStatus.FINALISING, PayrollRunStatus.FINALISED, PayrollRunStatus.REOPENING);

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private HrSettingsRepository settingsRepository;

  @Autowired private HrAccessService hrAccessService;

  private Clock clock = Clock.system(HrDateUtils.ZONE);

  /** Tests pin the clock. */
  void setClock(Clock clock) {
    this.clock = clock;
  }

  private static final DateTimeFormatter MONTH =
      DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

  /**
   * @param shopId tenant shop
   * @param period salary month {@code YYYY-MM}
   */
  public void assertOpen(String shopId, String period) {
    assertOpen(shopId, List.of(period));
  }

  /** One indexed read ({@code (shopId, period)} unique) for all periods of a request. */
  public void assertOpen(String shopId, Collection<String> periods) {
    Set<String> locked = lockedPeriods(shopId, periods);
    if (!locked.isEmpty()) {
      throw new BaseException(ErrorCode.HR_PERIOD_LOCKED,
          "Payroll for " + String.join(", ", locked)
              + " is finalised, so it cannot be changed. Reopen payroll first");
    }
  }

  /** The given periods that are locked (for read screens that show a "locked" flag). */
  public Set<String> lockedPeriods(String shopId, Collection<String> periods) {
    Set<String> locked = new TreeSet<>();
    if (periods == null || periods.isEmpty()) {
      return locked;
    }
    Query query = Query.query(Criteria.where("shopId").is(shopId)
        .and("period").in(new TreeSet<>(periods))
        .and("status").in(LOCKED));
    query.fields().include("period");
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    for (PayrollRun run : mongoTemplate.find(query, PayrollRun.class)) {
      locked.add(run.getPeriod());
    }
    return locked;
  }

  /**
   * Today's lock, then the close (payroll-cycle P2.1): a period whose cycle ended before today is
   * refused unless {@code userId} may run payroll. Reads the permissions only when a period is
   * closed.
   */
  public void assertOpenFor(String userId, String shopId, Collection<String> periods) {
    assertOpenFor(userId, shopId, periods, startDay(shopId));
  }

  /** As above, with the start day of the settings the caller already read (no settings read). */
  public void assertOpenFor(String userId, String shopId, Collection<String> periods,
      int startDay) {
    assertOpen(shopId, periods);
    Set<String> closed = closedPeriods(periods, startDay);
    if (!closed.isEmpty() && !canRunPayroll(userId, shopId)) {
      throw new BaseException(ErrorCode.HR_PERIOD_CLOSED, "Attendance for "
          + String.join(", ", closed.stream().map(PeriodLockService::monthLabel).toList())
          + " is closed for the payroll review. Ask the person who runs payroll.");
    }
  }

  public void assertOpenFor(String userId, String shopId, String period) {
    assertOpenFor(userId, shopId, List.of(period));
  }

  /** Locked periods plus the closed ones {@code userId} cannot change (read-only flags). */
  public Set<String> lockedPeriodsFor(String userId, String shopId, Collection<String> periods,
      int startDay) {
    Set<String> locked = lockedPeriods(shopId, periods);
    Set<String> closed = closedPeriods(periods, startDay);
    closed.removeAll(locked);
    if (!closed.isEmpty() && !canRunPayroll(userId, shopId)) {
      locked.addAll(closed);
    }
    return locked;
  }

  /** The given periods whose pay cycle has ended (today, Asia/Kolkata). */
  Set<String> closedPeriods(Collection<String> periods, int startDay) {
    Set<String> closed = new TreeSet<>();
    if (periods == null || periods.isEmpty()) {
      return closed;
    }
    LocalDate today = LocalDate.now(clock);
    for (String p : periods) {
      if (PayCycle.isClosed(p, startDay, today)) {
        closed.add(p);
      }
    }
    return closed;
  }

  private boolean canRunPayroll(String userId, String shopId) {
    return userId != null && hrAccessService.permissions(userId, shopId)
        .contains(HrPermission.RUN_PAYROLL);
  }

  /** "2026-12" → "December 2026". */
  static String monthLabel(String period) {
    try {
      return YearMonth.parse(period).format(MONTH);
    } catch (RuntimeException e) {
      return period;
    }
  }

  /** The shop has a run that is FINALISING, FINALISED or REOPENING (pay-cycle change guard). */
  public boolean hasLockedRun(String shopId) {
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("status").in(LOCKED));
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    return mongoTemplate.exists(query, PayrollRun.class);
  }

  /** The shop's salary-month start day (1 when nothing is stored). */
  public int startDay(String shopId) {
    HrSettings settings = settingsRepository.findByShopId(shopId).orElse(null);
    return PayCycle.startDay(settings);
  }
}
