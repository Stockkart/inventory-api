package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.port.ShopPrintBranding;
import com.inventory.hr.domain.model.DevicePairing;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.StatutorySettings;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrAuditAction;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.LeaveYearStartMonth;
import com.inventory.hr.domain.model.enums.OutsideAction;
import com.inventory.hr.domain.model.enums.PairingStatus;
import com.inventory.hr.domain.model.enums.PerDayBasis;
import com.inventory.hr.domain.repository.AttendanceDayRepository;
import com.inventory.hr.domain.repository.DevicePairingRepository;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.HrSettingsRepository;
import com.inventory.hr.mapper.HrSettingsMapper;
import com.inventory.hr.rest.dto.request.UpdateHrSettingsRequest;
import com.inventory.hr.rest.dto.response.HrSettingsResponse;
import com.inventory.hr.rest.dto.response.HrSetupStatusResponse;
import com.inventory.hr.service.HrAuditService.AuditEntry;
import com.inventory.hr.service.payroll.SalaryStructures;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.PayCycle;
import com.inventory.hr.validation.HrSettingsValidator;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * HR settings of a shop (R2). Reads serve the defaults without writing anything, so opening the
 * HR tab never creates a document; the first PUT stores it.
 */
@Slf4j
@Service
public class HrSettingsService {

  /** Weekly off before any change: Sunday from the start of time. */
  static final String SCHEDULE_START = "0000-01";
  static final String DEFAULT_WORK_START = "09:00";
  static final String DEFAULT_WORK_END = "21:00";
  static final int DEFAULT_GRACE_MINUTES = 15;
  static final BigDecimal DEFAULT_HALF_DAY_BELOW_HOURS = new BigDecimal("4");
  static final BigDecimal DEFAULT_OVERTIME_MULTIPLIER = new BigDecimal("1.5");
  static final int DEFAULT_RADIUS_METRES = 100;
  /** Away alerts: outside the shop circle this long counts as away (away-alerts D4). */
  public static final int DEFAULT_AWAY_AFTER_MINUTES = 10;
  static final String PAY_CYCLE_LOCKED_MESSAGE =
      "The salary month start can be changed only before any payroll is finalised.";

  @Autowired private HrSettingsRepository settingsRepository;

  @Autowired private EmployeeRepository employeeRepository;

  @Autowired private AttendanceDayRepository attendanceDayRepository;

  /** Shift use counts (employee-shifts S1.3, S1.4): one projected read of the shift history. */
  @Autowired private MongoTemplate mongoTemplate;

  /**
   * Read directly, not through {@code DevicePairingService}: that service already depends on this
   * one for the switch, and the count needs only the repository.
   */
  @Autowired private DevicePairingRepository pairingRepository;

  @Autowired private HrSettingsValidator validator;

  @Autowired private HrSettingsMapper mapper;

  @Autowired private HrPermissionGuard guard;

  @Autowired private PeriodLockService periodLockService;

  @Autowired private HrAuditService auditService;

  /** Whether the shop has the bill pictures the payslip can show (payslip-template T2.1). */
  @Autowired private ShopPrintBranding shopPrintBranding;

  /** Any HR permission may read the settings (R2.1; the tab is read-only without MANAGE_SETTINGS). */
  public HrSettingsResponse get(String userId, String shopId) {
    guard.requireAny(userId, shopId);
    HrSettings stored = settingsRepository.findByShopId(shopId).orElse(null);
    return toResponse(stored, shopId);
  }

  /**
   * Settings with defaults for the services that need them (attendance, payroll). No guard, no
   * cache: every call reads the document, so a saved change to a switch (self check-in, biometric
   * app) applies to the very next punch (R1.3).
   */
  public HrSettings effectiveSettings(String shopId) {
    return withDefaults(settingsRepository.findByShopId(shopId).orElse(null), shopId);
  }

  /**
   * Permission: {@code MANAGE_SETTINGS} for every field, the biometric app switch included (R1.7);
   * a refused request changes nothing. Every save is audited as one {@code SETTINGS_CHANGED} entry
   * with the before/after snapshot, which carries the switch (R1.8). Turning the biometric app
   * switch off touches nothing else: pairings and punches stay (R1.5).
   */
  public HrSettingsResponse update(String userId, String shopId, UpdateHrSettingsRequest request) {
    guard.require(userId, shopId, HrPermission.MANAGE_SETTINGS);
    validator.validate(request);
    HrSettings stored = settingsRepository.findByShopId(shopId).orElse(null);
    if (stored != null && request.getRevision() == null) {
      throw new ValidationException("revision is required: send the revision you last read");
    }
    if (request.getRevision() != null
        && !request.getRevision().equals(stored != null ? stored.getRevision() : null)) {
      throw concurrentUpdate();
    }
    HrSettings target = stored != null ? stored : newSettings(shopId);
    if (stored != null) {
      // the client's revision goes onto the entity, so @Version also catches a save that lands
      // between this read and ours
      target.setRevision(request.getRevision());
    }
    Map<String, Object> before = stored != null ? snapshot(withDefaults(stored, shopId)) : null;

    if (request.getWeeklyOff() != null) {
      String from = request.getWeeklyOff().getEffectiveFrom();
      // a new weekly-off rule may not start in a month whose payroll is finalised
      periodLockService.assertOpen(shopId, from);
      target.setWeeklyOffSchedule(
          applyWeeklyOff(target.getWeeklyOffSchedule(), from, request.getWeeklyOff().getDays()));
    }
    if (request.getWorkStart() != null) {
      target.setWorkStart(request.getWorkStart());
    }
    if (request.getWorkEnd() != null) {
      target.setWorkEnd(request.getWorkEnd());
    }
    if (request.getGraceMinutes() != null) {
      target.setGraceMinutes(request.getGraceMinutes());
    }
    if (request.getBreakTime() != null) {
      UpdateHrSettingsRequest.BreakChange b = request.getBreakTime();
      boolean on = b.getBreakStart() != null;
      target.setBreakStart(on ? b.getBreakStart() : null);
      target.setBreakMinutes(on ? b.getBreakMinutes() : null);
      target.setBreakBufferMinutes(on ? b.getBreakBufferMinutes() : null);
    }
    if (request.getHalfDayBelowHours() != null) {
      target.setHalfDayBelowHours(request.getHalfDayBelowHours());
    }
    if (request.getOvertimeEnabled() != null) {
      target.setOvertimeEnabled(request.getOvertimeEnabled());
    }
    if (request.getOvertimeMultiplier() != null) {
      target.setOvertimeMultiplier(request.getOvertimeMultiplier());
    }
    if (request.getPerDayBasis() != null) {
      target.setPerDayBasis(request.getPerDayBasis());
    }
    if (request.getLeaveYearStartMonth() != null) {
      target.setLeaveYearStartMonth(request.getLeaveYearStartMonth());
    }
    if (request.getPayCycleStartDay() != null
        && request.getPayCycleStartDay() != PayCycle.startDay(target)) {
      // locked runs keep the ranges of the start day they were finalised with; DRAFT runs pick
      // up the new range on their next recalculation (open / finalise recalculate)
      if (periodLockService.hasLockedRun(shopId)) {
        throw new BaseException(ErrorCode.HR_RUN_STATE_CONFLICT, PAY_CYCLE_LOCKED_MESSAGE);
      }
      target.setPayCycleStartDay(request.getPayCycleStartDay());
    }
    if (request.getLockReminderDays() != null) {
      target.setLockReminderDays(request.getLockReminderDays());
    }
    if (request.getReviewDays() != null) {
      target.setReviewDays(request.getReviewDays());
    }
    if (request.getSalaryStructure() != null) {
      target.setSalaryStructure(SalaryStructures.normalised(request.getSalaryStructure()));
    }
    if (request.getStatutory() != null) {
      StatutorySettings st = request.getStatutory();
      target.setStatutory(new StatutorySettings(
          Boolean.TRUE.equals(st.getPfEnabled()), Boolean.TRUE.equals(st.getEsiEnabled()),
          Boolean.TRUE.equals(st.getPtEnabled()), st.getPtState()));
    }
    if (request.getAttendanceCapture() != null) {
      target.setAttendanceCapture(
          applyAttendanceCapture(target.getAttendanceCapture(), request.getAttendanceCapture()));
    }
    List<HrSettings.Shift> removedShifts = List.of();
    if (request.getShifts() != null) {
      List<HrSettings.Shift> currentShifts = target.getShifts() != null ? target.getShifts()
          : List.of();
      List<HrSettings.Shift> next = applyShifts(currentShifts, request.getShifts());
      Set<String> kept = new LinkedHashSet<>();
      next.forEach(s -> kept.add(s.getId()));
      removedShifts = currentShifts.stream().filter(s -> !kept.contains(s.getId())).toList();
      target.setShifts(next);
    }
    if (request.getPayslip() != null) {
      target.setPayslip(PayslipTemplates.normalised(request.getPayslip()));
    }
    HrSettings merged = withDefaults(target, shopId);
    validator.validateHours(merged.getWorkStart(), merged.getWorkEnd());
    HrSettingsValidator.validateShifts(merged.getShifts(), merged);
    assertNotInUse(shopId, removedShifts);
    validator.validateAttendanceCapture(merged.getAttendanceCapture());
    if (request.getAttendanceCapture() != null
        && request.getAttendanceCapture().getAwayAlerts() != null) {
      validator.validateAwayAlerts(merged.getAttendanceCapture());
    }

    target.setUpdatedAt(Instant.now());
    target.setUpdatedByUserId(userId);
    HrSettings saved;
    try {
      saved = settingsRepository.save(target);
    } catch (OptimisticLockingFailureException | DuplicateKeyException e) {
      // lost update, or two first saves raced on the unique shopId index
      throw concurrentUpdate();
    } catch (DataAccessException e) {
      log.error("Database error while saving HR settings for shop {}: {}", shopId, e.getMessage());
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error saving HR settings");
    }
    auditService.record(AuditEntry.of(shopId, userId, HrAuditAction.SETTINGS_CHANGED,
        "HR_SETTINGS", saved.getId(), before, snapshot(withDefaults(saved, shopId))));
    return toResponse(saved, shopId);
  }

  /**
   * The shifts of a save (employee-shifts S1.2): names trimmed, a shift without an id gets a new
   * one, a known id keeps it; an id the shop does not have is refused.
   */
  static List<HrSettings.Shift> applyShifts(List<HrSettings.Shift> current,
      List<HrSettings.Shift> sent) {
    Set<String> known = new LinkedHashSet<>();
    current.forEach(s -> known.add(s.getId()));
    Set<String> seen = new LinkedHashSet<>();
    List<HrSettings.Shift> next = new ArrayList<>();
    for (HrSettings.Shift s : sent) {
      if (s == null) {
        throw new ValidationException("Each shift needs a name, a start and an end");
      }
      String id = s.getId() != null && !s.getId().isBlank() ? s.getId() : null;
      if (id != null && !known.contains(id)) {
        throw new ValidationException("This shift no longer exists. Reload and try again");
      }
      if (id == null) {
        id = UUID.randomUUID().toString();
      }
      if (!seen.add(id)) {
        throw new ValidationException("Each shift may appear only once");
      }
      next.add(new HrSettings.Shift(id, s.getName() != null ? s.getName().trim() : null,
          s.getWorkStart(), s.getWorkEnd(), blankToNull(s.getBreakStart()), s.getBreakMinutes(),
          s.getBreakBufferMinutes(), s.getGraceMinutes()));
    }
    return next;
  }

  /**
   * Refuses removing a shift that a current employee is on today or from a later date
   * (employee-shifts S1.3, D6) with HR_SHIFT_IN_USE and the number of people. A shift only in
   * past entries may go; those days then use the shop's hours. One read, only when a shift is
   * removed.
   */
  private void assertNotInUse(String shopId, List<HrSettings.Shift> removed) {
    if (removed.isEmpty()) {
      return;
    }
    Map<String, Long> inUse = shiftUse(shopId, removed.stream().map(HrSettings.Shift::getId)
        .toList(), true);
    for (HrSettings.Shift s : removed) {
      long n = inUse.getOrDefault(s.getId(), 0L);
      if (n > 0) {
        throw new BaseException(ErrorCode.HR_SHIFT_IN_USE, n + (n == 1 ? " employee is" :
            " employees are") + " on " + s.getName() + ". Move them first.");
      }
    }
  }

  /**
   * Current employees per shift id: on it today, and with {@code orLater} also those given it
   * from a later date. One read of the ACTIVE employees that have any of the ids in their
   * shift history, projecting only that history (a few hundred rows per shop at most).
   */
  Map<String, Long> shiftUse(String shopId, List<String> shiftIds, boolean orLater) {
    Map<String, Long> counts = new LinkedHashMap<>();
    if (shiftIds.isEmpty()) {
      return counts;
    }
    Query query = Query.query(Criteria.where("shopId").is(shopId)
        .and("status").is(EmployeeStatus.ACTIVE).and("shiftChanges.shiftId").in(shiftIds));
    query.fields().include("shiftChanges");
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    java.time.LocalDate today = HrDateUtils.today();
    String day = HrDateUtils.format(today);
    for (Employee e : mongoTemplate.find(query, Employee.class)) {
      Set<String> on = new LinkedHashSet<>();
      Employee.ShiftChange current = WorkHours.changeOn(e.getShiftChanges(), today);
      if (current != null && current.getShiftId() != null) {
        on.add(current.getShiftId());
      }
      if (orLater && e.getShiftChanges() != null) {
        for (Employee.ShiftChange c : e.getShiftChanges()) {
          if (c.getFrom() != null && c.getFrom().compareTo(day) > 0 && c.getShiftId() != null) {
            on.add(c.getShiftId());
          }
        }
      }
      on.forEach(id -> counts.merge(id, 1L, Long::sum));
    }
    return counts;
  }

  private static String blankToNull(String value) {
    return value != null && !value.isBlank() ? value.trim() : null;
  }

  /** Empty-state guide (R13.6). Three cheap indexed reads. */
  public HrSetupStatusResponse setupStatus(String userId, String shopId) {
    guard.requireAny(userId, shopId);
    return new HrSetupStatusResponse(
        settingsRepository.existsByShopId(shopId),
        employeeRepository.countByShopIdAndStatus(shopId, EmployeeStatus.ACTIVE),
        attendanceDayRepository.existsByShopId(shopId));
  }

  /** Weekly-off days that apply in {@code period}: latest entry with effectiveFrom ≤ period. */
  public static List<DayOfWeek> weeklyOffFor(HrSettings settings, String period) {
    List<HrSettings.WeeklyOffEntry> schedule = settings != null ? settings.getWeeklyOffSchedule()
        : null;
    if (schedule == null || schedule.isEmpty()) {
      return List.of(DayOfWeek.SUNDAY);
    }
    HrSettings.WeeklyOffEntry match = null;
    for (HrSettings.WeeklyOffEntry entry : schedule) {
      if (entry.getEffectiveFrom().compareTo(period) <= 0
          && (match == null || entry.getEffectiveFrom().compareTo(match.getEffectiveFrom()) > 0)) {
        match = entry;
      }
    }
    // a period before the first entry falls back to the default
    return match != null ? List.copyOf(match.getDays()) : List.of(DayOfWeek.SUNDAY);
  }

  /**
   * The schedule with a new rule from {@code from} on. Entries starting on or after {@code from}
   * are replaced: the newest change wins for every later month. YYYY-MM strings sort by time.
   */
  static List<HrSettings.WeeklyOffEntry> applyWeeklyOff(
      List<HrSettings.WeeklyOffEntry> current, String from, List<DayOfWeek> days) {
    List<HrSettings.WeeklyOffEntry> schedule = new ArrayList<>();
    if (current == null || current.isEmpty()) {
      schedule.add(new HrSettings.WeeklyOffEntry(SCHEDULE_START, List.of(DayOfWeek.SUNDAY)));
    } else {
      schedule.addAll(current);
    }
    schedule.removeIf(e -> e.getEffectiveFrom().compareTo(from) >= 0);
    schedule.add(new HrSettings.WeeklyOffEntry(from, days.stream().sorted().toList()));
    schedule.sort(Comparator.comparing(HrSettings.WeeklyOffEntry::getEffectiveFrom));
    return schedule;
  }

  private HrSettingsResponse toResponse(HrSettings stored, String shopId) {
    HrSettings effective = withDefaults(stored, shopId);
    HrSettingsResponse response = mapper.toResponse(effective);
    response.setSaved(stored != null);
    String currentPeriod = PayCycle.currentPeriod(PayCycle.startDay(effective));
    response.setCurrentWeeklyOffDays(weeklyOffFor(effective, currentPeriod));
    response.setCurrentSalaryPeriod(currentPeriod);
    response.setAttendanceCapture(captureDto(effective.getAttendanceCapture()));
    response.setPairedEmployeeCount(pairedEmployeeCount(shopId));
    response.setShifts(shiftDtos(effective.getShifts(), shopId));
    response.setPayslip(PayslipTemplates.withDefaults(effective.getPayslip()));
    response.setPayslipPictures(payslipPictures(shopId));
    return response;
  }

  /** The bill pictures the payslip can show; none when they cannot be read now (T2.1, T2.2). */
  private HrSettingsResponse.PayslipPicturesDto payslipPictures(String shopId) {
    ShopPrintBranding.Pictures pictures = null;
    try {
      pictures = shopPrintBranding != null ? shopPrintBranding.pictures(shopId) : null;
    } catch (RuntimeException e) {
      log.warn("Shop pictures for the payslip settings not read for shop {}: {}", shopId,
          e.getClass().getSimpleName());
    }
    return new HrSettingsResponse.PayslipPicturesDto(pictures != null && pictures.logo(),
        pictures != null && pictures.signature());
  }

  /** The shifts with how many current employees are on each today (S1.4); no read without shifts. */
  private List<HrSettingsResponse.ShiftDto> shiftDtos(List<HrSettings.Shift> shifts,
      String shopId) {
    List<HrSettingsResponse.ShiftDto> rows = new ArrayList<>();
    if (shifts == null || shifts.isEmpty()) {
      return rows;
    }
    Map<String, Long> today = shiftUse(shopId,
        shifts.stream().map(HrSettings.Shift::getId).toList(), false);
    for (HrSettings.Shift s : shifts) {
      HrSettingsResponse.ShiftDto dto = mapper.toShiftDto(s);
      dto.setActiveEmployees(today.getOrDefault(s.getId(), 0L));
      rows.add(dto);
    }
    return rows;
  }

  /**
   * Current (not exited) employees with an active paired phone (R1.9). One read of the shop's
   * active pairings (employee ids), then one count of those employees that are still ACTIVE: an
   * exit unpairs the phone only when the exit date arrives (R3.4), so an employee set to Exited
   * with a later date may still hold an active pairing and must not be counted.
   */
  long pairedEmployeeCount(String shopId) {
    Set<String> employeeIds = new LinkedHashSet<>();
    for (DevicePairing p : pairingRepository.findByShopIdAndStatus(shopId, PairingStatus.ACTIVE)) {
      employeeIds.add(p.getEmployeeId());
    }
    if (employeeIds.isEmpty()) {
      return 0;
    }
    return employeeRepository.countByShopIdAndIdInAndStatus(shopId, employeeIds,
        EmployeeStatus.ACTIVE);
  }

  static final String SELF_CHECK_IN_REMOVED =
      "Check-in from the browser has been removed. Staff check in with the Stockkart Team app";

  /**
   * The stored capture settings with the sent fields applied (null = keep). The stored object is
   * not changed.
   */
  static HrSettings.AttendanceCapture applyAttendanceCapture(HrSettings.AttendanceCapture current,
      UpdateHrSettingsRequest.AttendanceCaptureChange change) {
    HrSettings.AttendanceCapture c = current != null
        ? new HrSettings.AttendanceCapture(current.getSelfCheckIn(), current.getBiometricApp(),
            current.getLocationCheck(), current.getShopLat(), current.getShopLng(),
            current.getRadiusMetres(), current.getOutsideAction(), current.getAwayAlerts())
        : new HrSettings.AttendanceCapture();
    // hr-improvements R4: check-in from a browser is removed. Turning it on is refused, and a
    // stored "on" is written back as off with the next save.
    if (Boolean.TRUE.equals(change.getSelfCheckIn())) {
      throw new ValidationException(SELF_CHECK_IN_REMOVED);
    }
    c.setSelfCheckIn(false);
    if (change.getBiometricApp() != null) {
      c.setBiometricApp(change.getBiometricApp());
    }
    if (change.getLocationCheck() != null) {
      c.setLocationCheck(change.getLocationCheck());
    }
    if (change.getShopLat() != null) {
      c.setShopLat(change.getShopLat());
    }
    if (change.getShopLng() != null) {
      c.setShopLng(change.getShopLng());
    }
    if (change.getRadiusMetres() != null) {
      c.setRadiusMetres(change.getRadiusMetres());
    }
    if (change.getOutsideAction() != null) {
      c.setOutsideAction(change.getOutsideAction());
    }
    if (change.getAwayAlerts() != null) {
      // replaced as a whole, like the break; a null field inside is stored as its default
      UpdateHrSettingsRequest.AwayAlertsChange a = change.getAwayAlerts();
      c.setAwayAlerts(awayAlertsWithDefaults(new HrSettings.AwayAlerts(a.getEnabled(),
          a.getAwayAfterMinutes(), a.getNotifyApprovers(), a.getNotifyWorker(),
          a.getWorkHoursOnly())));
    }
    return c;
  }

  /**
   * Capture settings with every null replaced by its default (all three switches off, 100 m,
   * BLOCK). The biometric app switch is off for every shop that has not saved it, new or existing
   * at release (R1.1).
   */
  static HrSettings.AttendanceCapture captureWithDefaults(HrSettings.AttendanceCapture stored) {
    HrSettings.AttendanceCapture c = new HrSettings.AttendanceCapture();
    // hr-improvements R4: always off, whatever is stored, so My HR refuses every check-in
    c.setSelfCheckIn(false);
    c.setBiometricApp(stored != null && Boolean.TRUE.equals(stored.getBiometricApp()));
    c.setLocationCheck(stored != null && Boolean.TRUE.equals(stored.getLocationCheck()));
    c.setShopLat(stored != null ? stored.getShopLat() : null);
    c.setShopLng(stored != null ? stored.getShopLng() : null);
    c.setRadiusMetres(value(stored != null ? stored.getRadiusMetres() : null,
        DEFAULT_RADIUS_METRES));
    c.setOutsideAction(value(stored != null ? stored.getOutsideAction() : null,
        OutsideAction.BLOCK));
    c.setAwayAlerts(awayAlertsWithDefaults(stored != null ? stored.getAwayAlerts() : null));
    return c;
  }

  /** Away alerts with every null replaced by its default (off, 10 min, everyone told, work hours). */
  public static HrSettings.AwayAlerts awayAlertsWithDefaults(HrSettings.AwayAlerts stored) {
    return new HrSettings.AwayAlerts(
        stored != null && Boolean.TRUE.equals(stored.getEnabled()),
        value(stored != null ? stored.getAwayAfterMinutes() : null, DEFAULT_AWAY_AFTER_MINUTES),
        stored == null || !Boolean.FALSE.equals(stored.getNotifyApprovers()),
        stored == null || !Boolean.FALSE.equals(stored.getNotifyWorker()),
        stored == null || !Boolean.FALSE.equals(stored.getWorkHoursOnly()));
  }

  /**
   * Whether Away alerts are in force for the shop (away-alerts L2.1): switched on, and the things
   * they need still on (location check with the shop location, the Attendance app). A switch left
   * on after one of those was turned off is not in force.
   */
  public static boolean awayAlertsActive(HrSettings.AttendanceCapture capture) {
    return capture != null && capture.getAwayAlerts() != null
        && Boolean.TRUE.equals(capture.getAwayAlerts().getEnabled())
        && Boolean.TRUE.equals(capture.getLocationCheck())
        && capture.getShopLat() != null && capture.getShopLng() != null
        && Boolean.TRUE.equals(capture.getBiometricApp());
  }

  private static HrSettingsResponse.AttendanceCaptureDto captureDto(
      HrSettings.AttendanceCapture c) {
    HrSettingsResponse.AttendanceCaptureDto dto = new HrSettingsResponse.AttendanceCaptureDto();
    dto.setSelfCheckIn(Boolean.TRUE.equals(c.getSelfCheckIn()));
    dto.setBiometricApp(Boolean.TRUE.equals(c.getBiometricApp()));
    dto.setLocationCheck(Boolean.TRUE.equals(c.getLocationCheck()));
    dto.setShopLat(c.getShopLat());
    dto.setShopLng(c.getShopLng());
    dto.setRadiusMetres(c.getRadiusMetres());
    dto.setOutsideAction(c.getOutsideAction());
    HrSettings.AwayAlerts a = awayAlertsWithDefaults(c.getAwayAlerts());
    HrSettingsResponse.AwayAlertsDto away = new HrSettingsResponse.AwayAlertsDto();
    away.setEnabled(a.getEnabled());
    away.setAwayAfterMinutes(a.getAwayAfterMinutes());
    away.setNotifyApprovers(a.getNotifyApprovers());
    away.setNotifyWorker(a.getNotifyWorker());
    away.setWorkHoursOnly(a.getWorkHoursOnly());
    dto.setAwayAlerts(away);
    return dto;
  }

  /** Copy with every null replaced by its default; the stored object is not changed. */
  static HrSettings withDefaults(HrSettings stored, String shopId) {
    HrSettings s = new HrSettings();
    if (stored != null) {
      s.setId(stored.getId());
      s.setShopId(stored.getShopId());
      s.setRevision(stored.getRevision());
      s.setCreatedAt(stored.getCreatedAt());
      s.setUpdatedAt(stored.getUpdatedAt());
      s.setUpdatedByUserId(stored.getUpdatedByUserId());
    } else {
      s.setShopId(shopId);
    }
    List<HrSettings.WeeklyOffEntry> schedule =
        stored != null && stored.getWeeklyOffSchedule() != null
            && !stored.getWeeklyOffSchedule().isEmpty()
            ? stored.getWeeklyOffSchedule()
            : List.of(new HrSettings.WeeklyOffEntry(SCHEDULE_START, List.of(DayOfWeek.SUNDAY)));
    s.setWeeklyOffSchedule(new ArrayList<>(schedule));
    s.setWorkStart(value(stored != null ? stored.getWorkStart() : null, DEFAULT_WORK_START));
    s.setWorkEnd(value(stored != null ? stored.getWorkEnd() : null, DEFAULT_WORK_END));
    s.setGraceMinutes(value(stored != null ? stored.getGraceMinutes() : null,
        DEFAULT_GRACE_MINUTES));
    // no break unless start and length are both stored; the buffer then defaults to 0
    boolean breakOn = stored != null && stored.getBreakStart() != null
        && stored.getBreakMinutes() != null;
    s.setBreakStart(breakOn ? stored.getBreakStart() : null);
    s.setBreakMinutes(breakOn ? stored.getBreakMinutes() : null);
    s.setBreakBufferMinutes(breakOn ? value(stored.getBreakBufferMinutes(), 0) : null);
    s.setHalfDayBelowHours(value(stored != null ? stored.getHalfDayBelowHours() : null,
        DEFAULT_HALF_DAY_BELOW_HOURS));
    s.setOvertimeEnabled(value(stored != null ? stored.getOvertimeEnabled() : null, false));
    s.setOvertimeMultiplier(value(stored != null ? stored.getOvertimeMultiplier() : null,
        DEFAULT_OVERTIME_MULTIPLIER));
    s.setPerDayBasis(value(stored != null ? stored.getPerDayBasis() : null,
        PerDayBasis.CALENDAR_DAYS));
    s.setLeaveYearStartMonth(value(stored != null ? stored.getLeaveYearStartMonth() : null,
        LeaveYearStartMonth.JANUARY));
    s.setPayCycleStartDay(PayCycle.startDay(stored));
    s.setLockReminderDays(PayCycle.lockReminderDays(stored));
    s.setReviewDays(PayCycle.reviewDays(stored));
    s.setSalaryStructure(stored != null ? stored.getSalaryStructure() : null);
    StatutorySettings st =
        stored != null ? stored.getStatutory() : null;
    s.setStatutory(new StatutorySettings(
        st != null && Boolean.TRUE.equals(st.getPfEnabled()),
        st != null && Boolean.TRUE.equals(st.getEsiEnabled()),
        st != null && Boolean.TRUE.equals(st.getPtEnabled()),
        st != null ? st.getPtState() : null));
    s.setAttendanceCapture(captureWithDefaults(stored != null ? stored.getAttendanceCapture()
        : null));
    s.setShifts(stored != null && stored.getShifts() != null
        ? new ArrayList<>(stored.getShifts()) : new ArrayList<>());
    // as stored: null = today's payslip; PayslipTemplates fills the defaults where it is read
    s.setPayslip(stored != null ? stored.getPayslip() : null);
    return s;
  }

  private static HrSettings newSettings(String shopId) {
    HrSettings s = new HrSettings();
    s.setShopId(shopId);
    s.setCreatedAt(Instant.now());
    return s;
  }

  private static Map<String, Object> snapshot(HrSettings s) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("weeklyOffSchedule", s.getWeeklyOffSchedule().stream()
        .map(e -> e.getEffectiveFrom() + ":" + e.getDays()).toList());
    m.put("workStart", s.getWorkStart());
    m.put("workEnd", s.getWorkEnd());
    m.put("graceMinutes", s.getGraceMinutes());
    m.put("breakStart", s.getBreakStart());
    m.put("breakMinutes", s.getBreakMinutes());
    m.put("breakBufferMinutes", s.getBreakBufferMinutes());
    m.put("halfDayBelowHours", Objects.toString(s.getHalfDayBelowHours()));
    m.put("overtimeEnabled", s.getOvertimeEnabled());
    m.put("overtimeMultiplier", Objects.toString(s.getOvertimeMultiplier()));
    m.put("perDayBasis", String.valueOf(s.getPerDayBasis()));
    m.put("leaveYearStartMonth", String.valueOf(s.getLeaveYearStartMonth()));
    m.put("payCycleStartDay", s.getPayCycleStartDay());
    m.put("lockReminderDays", s.getLockReminderDays());
    m.put("reviewDays", s.getReviewDays());
    m.put("salaryStructure", Objects.toString(s.getSalaryStructure(), null));
    m.put("statutory", Objects.toString(s.getStatutory(), null));
    m.put("shifts", s.getShifts() == null ? List.of() : s.getShifts().stream()
        .map(x -> x.getName() + " " + x.getWorkStart() + "-" + x.getWorkEnd()
            + (x.getBreakStart() != null ? " break " + x.getBreakStart() : "")
            + (x.getBreakMinutes() != null ? " " + x.getBreakMinutes() + "m" : "")
            + (x.getBreakBufferMinutes() != null ? " +" + x.getBreakBufferMinutes() + "m" : "")
            + (x.getGraceMinutes() != null ? " grace " + x.getGraceMinutes() + "m" : ""))
        .toList());
    m.put("payslip", Objects.toString(PayslipTemplates.withDefaults(s.getPayslip())));
    HrSettings.AttendanceCapture c = s.getAttendanceCapture();
    if (c != null) {
      m.put("selfCheckIn", c.getSelfCheckIn());
      // the biometric app switch is audited like every other setting: old and new value (R1.8)
      m.put("biometricApp", c.getBiometricApp());
      m.put("locationCheck", c.getLocationCheck());
      // whether the shop location is set, not where it is
      m.put("shopLocationSet", c.getShopLat() != null && c.getShopLng() != null);
      m.put("radiusMetres", c.getRadiusMetres());
      m.put("outsideAction", String.valueOf(c.getOutsideAction()));
      HrSettings.AwayAlerts a = awayAlertsWithDefaults(c.getAwayAlerts());
      m.put("awayAlertsEnabled", a.getEnabled());
      m.put("awayAfterMinutes", a.getAwayAfterMinutes());
      m.put("awayNotifyApprovers", a.getNotifyApprovers());
      m.put("awayNotifyWorker", a.getNotifyWorker());
      m.put("awayWorkHoursOnly", a.getWorkHoursOnly());
    }
    return m;
  }

  private static <T> T value(T value, T fallback) {
    return value != null ? value : fallback;
  }

  private static BaseException concurrentUpdate() {
    return new BaseException(ErrorCode.HR_CONCURRENT_UPDATE,
        ErrorCode.HR_CONCURRENT_UPDATE.getMessage());
  }
}
