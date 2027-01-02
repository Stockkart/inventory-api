package com.inventory.hr.service;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.PunchFlag;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.domain.repository.PunchRepository;
import com.inventory.hr.rest.dto.response.PunchResponse;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Punches → derived attendance days (design D2–D4). A derived write lands only when no day is
 * stored yet or the stored day is itself derived (SELF_CHECK_IN or BIOMETRIC_APP) with no more
 * punches than the new result: one upsert whose filter requires exactly that, so a
 * hand-made mark (MANUAL, BULK_PRESENT or null source) is never changed (R7.9), and a racing older
 * result never overwrites a newer one. When the filter does not match, the upsert's insert hits
 * the unique {@code (shopId, employeeId, date)} index and is dropped. The day's source is that of
 * its earliest punch (R8.1–R8.2), so a day can move between SELF_CHECK_IN and
 * BIOMETRIC_APP when an earlier punch arrives late.
 */
@Slf4j
@Service
public class PunchDayService {

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private PunchRepository punchRepository;

  @Autowired private HrPermissionGuard guard;

  @Autowired private HrSettingsService settingsService;

  /** One employee-day, oldest first (index {@code (shopId, employeeId, localDate)}). */
  public List<Punch> punchesOf(String shopId, String employeeId, String date) {
    return punchRepository.findByShopIdAndEmployeeIdAndLocalDateOrderByAtAsc(shopId, employeeId,
        date);
  }

  /**
   * Derives the day now (Asia/Kolkata), with the employee's work end on that date (own, shift,
   * else the shop's; employee-shifts S3.1), on the next morning for hours that cross midnight
   * (S6.4).
   */
  public static PunchDayDeriver.Derived derive(List<Punch> punches, Employee employee,
      String date, HrSettings settings) {
    Instant now = Instant.now();
    LocalDate today = now.atZone(HrDateUtils.ZONE).toLocalDate();
    LocalTime time = now.atZone(HrDateUtils.ZONE).toLocalTime();
    LocalDate day = HrDateUtils.parseDate(date);
    return PunchDayDeriver.derive(punches, day, today, time, workEnd(employee, settings, day),
        WorkDates.reading(settings, employee, day));
  }

  /**
   * R4.4, R13.4 on read, for a stored derived day (the stored flag may be out of date): an odd
   * number of punches and the day is over. A day derived before sessions existed had an
   * out-time from two punches on, so it misses a check-out only without one.
   */
  public static boolean missingCheckOut(AttendanceDay day, Employee employee, HrSettings settings) {
    return missingCheckOut(day, employee, settings, Instant.now());
  }

  /**
   * {@link #missingCheckOut(AttendanceDay, Employee, HrSettings)} as of {@code now}: a night
   * shift's day is over at its end on the next morning (employee-shifts S6.4).
   */
  static boolean missingCheckOut(AttendanceDay day, Employee employee, HrSettings settings,
      Instant now) {
    if (day == null || !AttendanceSource.isDerived(day.getSource())) {
      return false;
    }
    if ((day.getSessions() == null || day.getSessions().isEmpty()) && day.getOutTime() != null) {
      return false;
    }
    LocalDate date = HrDateUtils.parseDate(day.getDate());
    return PunchDayDeriver.isMissingCheckOut(day.getPunchCount(), date,
        now.atZone(HrDateUtils.ZONE).toLocalDate(), now.atZone(HrDateUtils.ZONE).toLocalTime(),
        workEnd(employee, settings, date),
        WorkDates.reading(settings, employee, date).overnight());
  }

  /**
   * The day's worked minutes and break flags (R13.3, R14.2–R14.3) under the employee's break on
   * {@code date} (own, shift, else the shop's), across midnight for hours that cross it (S6.3).
   */
  public static DaySessions.Worked worked(PunchDayDeriver.Derived derived, Employee employee,
      String date, HrSettings settings) {
    if (derived == null) {
      return DaySessions.Worked.NONE;
    }
    LocalDate day = HrDateUtils.parseDate(date);
    return DaySessions.worked(derived.sessions(),
        DaySessions.BreakRule.of(employee, settings, day),
        WorkDates.reading(settings, employee, day));
  }

  /**
   * The stored day source for a derived day (R8.1–R8.2): BIOMETRIC_APP when the earliest punch
   * came from the Attendance app, REQUEST when it came from an approved attendance request, CARD
   * when it came from a scanned staff card,
   * else SELF_CHECK_IN (My HR, and any punch without a source).
   */
  public static AttendanceSource derivedSource(PunchSource primary) {
    if (primary == PunchSource.BIOMETRIC_APP) {
      return AttendanceSource.BIOMETRIC_APP;
    }
    if (primary == PunchSource.CARD) {
      return AttendanceSource.CARD;
    }
    return primary == PunchSource.REQUEST ? AttendanceSource.REQUEST
        : AttendanceSource.SELF_CHECK_IN;
  }

  /**
   * Writes the derived day when allowed (see class comment).
   *
   * @return the day as written, or null when nothing was written (no punch, a hand-made
   *     mark, or a newer derived result)
   */
  public AttendanceDay writeDerived(String shopId, Employee employee, String date,
      HrSettings settings, PunchDayDeriver.Derived derived) {
    if (derived == null || derived.isEmpty()) {
      return null;
    }
    AttendanceDay day = derivedDay(shopId, employee, date, settings, derived);
    try {
      mongoTemplate.upsert(replaceableDay(shopId, employee.getId(), date, derived.punchCount()),
          derivedUpdate(day), AttendanceDay.class);
      return day;
    } catch (DuplicateKeyException e) {
      // a hand-made mark, or a derived day from more punches, is already stored: it wins
      return null;
    }
  }

  /**
   * {@link #rederive} for one employee's dates, safe inside {@code MongoTx.run} (team-app-fixes
   * R8.4: attendance comes back when approved leave is cancelled). The same rule as {@link
   * #writeDerived} decides, but from a read of the stored days instead of an upsert that may hit
   * the unique index: inside a transaction that duplicate-key error would abort the whole flow.
   * A date with no stored day gets an insert; a stored derived day with no more punches gets
   * an update; a hand-made mark, or a derived day from more punches, is left alone. Days
   * without punches stay unmarked.
   *
   * @param employee needs {@code id}, the work hours, the break fields and {@code shiftChanges}
   * @return the days written, by date
   */
  public Map<String, AttendanceDay> rederiveDays(String shopId, Employee employee,
      Collection<String> dates, HrSettings settings) {
    Map<String, AttendanceDay> written = new HashMap<>();
    if (dates == null || dates.isEmpty()) {
      return written;
    }
    Query punchQuery = Query.query(Criteria.where("shopId").is(shopId).and("employeeId")
        .is(employee.getId()).and("localDate").in(dates));
    punchQuery.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    Map<String, List<Punch>> byDate = new HashMap<>();
    for (Punch p : mongoTemplate.find(punchQuery, Punch.class)) {
      byDate.computeIfAbsent(p.getLocalDate(), x -> new ArrayList<>()).add(p);
    }
    if (byDate.isEmpty()) {
      return written;
    }
    Query dayQuery = Query.query(Criteria.where("shopId").is(shopId).and("employeeId")
        .is(employee.getId()).and("date").in(byDate.keySet()));
    dayQuery.fields().include("date", "source", "punchCount");
    dayQuery.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    Map<String, AttendanceDay> stored = new HashMap<>();
    for (AttendanceDay d : mongoTemplate.find(dayQuery, AttendanceDay.class)) {
      stored.put(d.getDate(), d);
    }
    for (Map.Entry<String, List<Punch>> e : byDate.entrySet()) {
      String date = e.getKey();
      PunchDayDeriver.Derived derived = derive(e.getValue(), employee, date, settings);
      if (derived.isEmpty()) {
        continue;
      }
      AttendanceDay day = derivedDay(shopId, employee, date, settings, derived);
      AttendanceDay existing = stored.get(date);
      if (existing == null) {
        mongoTemplate.insert(day);
      } else if (AttendanceSource.isDerived(existing.getSource())
          && (existing.getPunchCount() == null
              || existing.getPunchCount() <= derived.punchCount())) {
        mongoTemplate.updateFirst(
            replaceableDay(shopId, employee.getId(), date, derived.punchCount()),
            derivedUpdate(day), AttendanceDay.class);
      } else {
        continue;
      }
      written.put(date, day);
    }
    return written;
  }

  /**
   * What {@link #rederiveRange} did.
   *
   * @param updated stored derived days written again from their punches
   * @param unchanged stored derived days whose punches give the same day
   * @param handMarked hand-made marks on days that have punches; never changed
   * @param skipped derived days that changed between the read and the write (a hand mark or a
   *     newer punch landed meanwhile), so they were left as they are
   */
  public record RederiveResult(int updated, int unchanged, int handMarked, int skipped) {}

  /**
   * Works out every stored derived day of {@code employees} in {@code [from, to]} again from its
   * punches, by today's rules (team-app-fixes R16.2: sessions, the break). Only days already
   * stored as derived (SELF_CHECK_IN, BIOMETRIC_APP, REQUEST) are written, under the same filter
   * as {@link #writeDerived}; hand-made marks are counted and left alone, and no day is created
   * (a derived day a manager cleared stays cleared). One punches read and one days read for the
   * range, one unordered bulk update.
   *
   * @param employees by id; need the work hours, the break fields and {@code shiftChanges}
   */
  public RederiveResult rederiveRange(String shopId, Map<String, Employee> employees, String from,
      String to, HrSettings settings, long maxTimeMs) {
    if (employees == null || employees.isEmpty()) {
      return new RederiveResult(0, 0, 0, 0);
    }
    Query punchQuery = Query.query(Criteria.where("shopId").is(shopId).and("employeeId")
        .in(employees.keySet()).and("localDate").gte(from).lte(to));
    punchQuery.maxTimeMsec(maxTimeMs).cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    Map<String, List<Punch>> byDay = new HashMap<>();
    for (Punch p : mongoTemplate.find(punchQuery, Punch.class)) {
      byDay.computeIfAbsent(AttendanceService.key(p.getEmployeeId(), p.getLocalDate()),
          x -> new ArrayList<>()).add(p);
    }
    if (byDay.isEmpty()) {
      return new RederiveResult(0, 0, 0, 0);
    }
    Query dayQuery = Query.query(Criteria.where("shopId").is(shopId).and("employeeId")
        .in(employees.keySet()).and("date").gte(from).lte(to));
    dayQuery.fields().include("employeeId", "date", "status", "inTime", "outTime", "sessions",
        "workedMinutes", "autoHalfDay", "source", "punchCount", "missingCheckOut");
    dayQuery.maxTimeMsec(maxTimeMs).cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    BulkOperations bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED,
        AttendanceDay.class);
    int planned = 0;
    int unchanged = 0;
    int handMarked = 0;
    for (AttendanceDay stored : mongoTemplate.find(dayQuery, AttendanceDay.class)) {
      List<Punch> punches = byDay.get(AttendanceService.key(stored.getEmployeeId(),
          stored.getDate()));
      Employee e = employees.get(stored.getEmployeeId());
      if (punches == null || e == null) {
        continue;
      }
      if (!AttendanceSource.isDerived(stored.getSource())) {
        handMarked++;
        continue;
      }
      PunchDayDeriver.Derived derived = derive(punches, e, stored.getDate(), settings);
      if (derived.isEmpty()) {
        continue;
      }
      AttendanceDay day = derivedDay(shopId, e, stored.getDate(), settings, derived);
      if (sameDerived(stored, day)) {
        unchanged++;
        continue;
      }
      bulk.updateOne(replaceableDay(shopId, e.getId(), stored.getDate(), derived.punchCount()),
          derivedUpdate(day));
      planned++;
    }
    int updated = planned > 0 ? bulk.execute().getMatchedCount() : 0;
    return new RederiveResult(updated, unchanged, handMarked, planned - updated);
  }

  private static boolean sameDerived(AttendanceDay stored, AttendanceDay day) {
    return stored.getSource() == day.getSource()
        && stored.getStatus() == day.getStatus()
        && Objects.equals(stored.getInTime(), day.getInTime())
        && Objects.equals(stored.getOutTime(), day.getOutTime())
        && Objects.equals(stored.getSessions(), day.getSessions())
        && Objects.equals(stored.getWorkedMinutes(), day.getWorkedMinutes())
        && Objects.equals(stored.getAutoHalfDay(), day.getAutoHalfDay())
        && Objects.equals(stored.getPunchCount(), day.getPunchCount())
        && Objects.equals(stored.getMissingCheckOut(), day.getMissingCheckOut());
  }

  /** The derived day as it is stored. */
  private static AttendanceDay derivedDay(String shopId, Employee employee, String date,
      HrSettings settings, PunchDayDeriver.Derived derived) {
    AttendanceDay day = new AttendanceDay();
    day.setShopId(shopId);
    day.setEmployeeId(employee.getId());
    day.setDate(date);
    day.setPeriod(HrDateUtils.periodOf(date));
    day.setInTime(derived.inTime());
    day.setOutTime(derived.outTime());
    day.setSessions(DaySessions.copy(derived.sessions()));
    Integer worked = worked(derived, employee, date, settings).workedMinutes();
    day.setWorkedMinutes(worked);
    // the existing half-day rule (R2.5), as for a hand-made Present with times
    boolean auto = DayStatusResolver.isAutoHalfDay(AttendanceStatus.PRESENT, worked, settings);
    day.setStatus(auto ? AttendanceStatus.HALF_DAY : AttendanceStatus.PRESENT);
    day.setAutoHalfDay(auto ? Boolean.TRUE : null);
    day.setSource(derivedSource(derived.primarySource()));
    day.setMarkedAt(Instant.now());
    day.setPunchCount(derived.punchCount());
    day.setMissingCheckOut(derived.missingCheckOut());
    return day;
  }

  /** The stored day a derived result may replace (see class comment). */
  private static Query replaceableDay(String shopId, String employeeId, String date,
      int punchCount) {
    return Query.query(Criteria.where("shopId").is(shopId)
        .and("employeeId").is(employeeId).and("date").is(date)
        .and("source").in(AttendanceSource.DERIVED)
        .orOperator(Criteria.where("punchCount").lte(punchCount),
            Criteria.where("punchCount").is(null)));
  }

  private static Update derivedUpdate(AttendanceDay day) {
    return new Update()
        .set("status", day.getStatus())
        .set("inTime", day.getInTime())
        .set("outTime", day.getOutTime())
        .set("sessions", day.getSessions())
        .set("workedMinutes", day.getWorkedMinutes())
        .set("autoHalfDay", day.getAutoHalfDay())
        .set("source", day.getSource())
        .set("period", day.getPeriod())
        .set("markedAt", day.getMarkedAt())
        .set("markedByUserId", null)
        .set("punchCount", day.getPunchCount())
        .set("missingCheckOut", day.getMissingCheckOut())
        .setOnInsert("shopId", day.getShopId())
        .setOnInsert("employeeId", day.getEmployeeId())
        .setOnInsert("date", day.getDate());
  }

  /**
   * Re-derives the given employee-days from their punches (R4.6: a hand-made mark was cleared).
   * One punches read for all of them; days without punches stay unmarked.
   *
   * @param keys {@code AttendanceService.key(employeeId, date)} values
   * @return the days written, by key
   */
  public Map<String, AttendanceDay> rederive(String shopId, Map<String, Employee> employees,
      Collection<String[]> keys, HrSettings settings) {
    Map<String, AttendanceDay> written = new HashMap<>();
    if (keys == null || keys.isEmpty()) {
      return written;
    }
    Set<String> ids = new LinkedHashSet<>();
    Set<String> dates = new LinkedHashSet<>();
    for (String[] k : keys) {
      ids.add(k[0]);
      dates.add(k[1]);
    }
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("employeeId").in(ids)
        .and("localDate").in(dates));
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS)
        .cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    Map<String, List<Punch>> byDay = new HashMap<>();
    for (Punch p : mongoTemplate.find(query, Punch.class)) {
      byDay.computeIfAbsent(AttendanceService.key(p.getEmployeeId(), p.getLocalDate()),
          x -> new ArrayList<>()).add(p);
    }
    for (String[] k : keys) {
      String key = AttendanceService.key(k[0], k[1]);
      List<Punch> punches = byDay.get(key);
      Employee e = employees.get(k[0]);
      if (punches == null || e == null) {
        continue;
      }
      AttendanceDay day = writeDerived(shopId, e, k[1], settings,
          derive(punches, e, k[1], settings));
      if (day != null) {
        written.put(key, day);
      }
    }
    return written;
  }

  /**
   * What the daily register needs from one employee-day's punches (R7.7, R8.1–R8.4).
   *
   * @param flags the union of the flags of the day's punches
   * @param primarySource source of the earliest punch; null when none has a time
   * @param punchCount every punch of the day ("no punch yet" needs zero)
   * @param sessions the punches paired in order (R15.2: shown under a hand-made mark)
   * @param punchTimes the punch times, oldest first (away-alerts L4.4: where away stretches end)
   */
  public record DaySummary(Set<PunchFlag> flags, PunchSource primarySource,
      int punchCount, List<AttendanceSession> sessions, List<Instant> punchTimes) {

    /** A summary without sessions. */
    public DaySummary(Set<PunchFlag> flags, PunchSource primarySource, int punchCount) {
      this(flags, primarySource, punchCount, List.of());
    }

    /** A summary without punch times. */
    public DaySummary(Set<PunchFlag> flags, PunchSource primarySource, int punchCount,
        List<AttendanceSession> sessions) {
      this(flags, primarySource, punchCount, sessions, List.of());
    }
  }

  /**
   * Flags of the punches of one day per {@code AttendanceService.key(employeeId, date)} (R8.4):
   * every punch of the day is read for the given employees ({@code $in}). Days whose punches
   * carry no flag have no entry. The month register shows icons only (R8.1).
   */
  public Map<String, Set<PunchFlag>> flagsByEmployeeDate(String shopId,
      Collection<String> employeeIds, String date, long maxTimeMs) {
    Map<String, Set<PunchFlag>> flags = new HashMap<>();
    for (Map.Entry<String, DaySummary> e
        : summaryByEmployeeDate(shopId, employeeIds, date, maxTimeMs).entrySet()) {
      if (!e.getValue().flags().isEmpty()) {
        flags.put(e.getKey(), e.getValue().flags());
      }
    }
    return flags;
  }

  /**
   * One read of the day's punches for the given employees, summarised per {@code
   * AttendanceService.key(employeeId, date)}; employees without a punch that day have no entry.
   * The daily register calls this for its one date.
   */
  public Map<String, DaySummary> summaryByEmployeeDate(String shopId,
      Collection<String> employeeIds, String date, long maxTimeMs) {
    Map<String, DaySummary> summaries = new HashMap<>();
    if (employeeIds == null || employeeIds.isEmpty()) {
      return summaries;
    }
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("employeeId")
        .in(employeeIds).and("localDate").is(date));
    query.fields().include("employeeId", "localDate", "at", "flags", "source");
    query.maxTimeMsec(maxTimeMs).cursorBatchSize(HrQueryRunner.BULK_BATCH_SIZE);
    Map<String, List<Punch>> byEmployee = new HashMap<>();
    for (Punch p : mongoTemplate.find(query, Punch.class)) {
      byEmployee.computeIfAbsent(p.getEmployeeId(), x -> new ArrayList<>()).add(p);
    }
    LocalDate day = HrDateUtils.parseDate(date);
    for (Map.Entry<String, List<Punch>> e : byEmployee.entrySet()) {
      // flags, source and sessions do not depend on the work end, so none is needed here
      PunchDayDeriver.Derived derived =
          PunchDayDeriver.derive(e.getValue(), day, day, LocalTime.MIN, null);
      summaries.put(AttendanceService.key(e.getKey(), date), new DaySummary(
          derived.flags(), derived.primarySource(), e.getValue().size(),
          derived.sessions(), derived.punches().stream().map(Punch::getAt).toList()));
    }
    return summaries;
  }

  /**
   * {@code GET /attendance/punches?employeeId=&date=} (VIEW_ATTENDANCE): one employee's punches of
   * a day with distance and flags (R3.7). Scoped by the request's shop, so an id from another
   * shop is a 404.
   */
  public List<PunchResponse> listForEmployee(String userId, String shopId, String employeeId,
      String date) {
    guard.require(userId, shopId, HrPermission.VIEW_ATTENDANCE);
    if (!StringUtils.hasText(employeeId)) {
      throw new ValidationException("employeeId is required");
    }
    if (!HrDateUtils.isDate(date)) {
      throw new ValidationException("date must be a date like 2025-04-07");
    }
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("_id").is(employeeId));
    query.fields().include("workStart", "workEnd", "shiftChanges");
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    Employee employee = mongoTemplate.findOne(query, Employee.class);
    if (employee == null) {
      throw new ResourceNotFoundException("Employee", "id", employeeId);
    }
    return toResponses(punchesOf(shopId, employeeId, date), employee, date,
        settingsService.effectiveSettings(shopId));
  }

  /**
   * Punches oldest first; {@code direction} is the one by order (R13.1), not the stored one, and
   * {@code counted} is always true.
   */
  static List<PunchResponse> toResponses(List<Punch> punches, Employee employee, String date,
      HrSettings settings) {
    PunchDayDeriver.Derived derived = derive(punches, employee, date, settings);
    List<Punch> sorted = new ArrayList<>(punches);
    sorted.sort(Comparator.comparing(Punch::getAt,
        Comparator.nullsLast(Comparator.naturalOrder())));
    List<PunchResponse> rows = new ArrayList<>(sorted.size());
    for (Punch p : sorted) {
      rows.add(new PunchResponse(p.getId(), p.getEmployeeId(), p.getAt(),
          p.getAt() != null ? PunchDayDeriver.hhmm(p.getAt()) : null, p.getLocalDate(),
          p.getSource(), derived.directionOf(p), p.getDistanceMetres(), p.getAccuracyMetres(),
          p.getFlags() != null ? List.copyOf(p.getFlags()) : List.of(), true,
          p.getDeviceModel()));
    }
    return rows;
  }

  /** The employee's work end on {@code date} ({@link WorkHours}, employee-shifts S3.1). */
  static LocalTime workEnd(Employee employee, HrSettings settings, LocalDate date) {
    return WorkHours.forDay(settings, employee, date).end();
  }
}
