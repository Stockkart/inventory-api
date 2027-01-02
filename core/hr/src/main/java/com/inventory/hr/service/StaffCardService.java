package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.StaffCard;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrAuditAction;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.PunchRepository;
import com.inventory.hr.rest.dto.request.PunchStaffCardRequest;
import com.inventory.hr.rest.dto.response.ScannedStaffCardResponse;
import com.inventory.hr.rest.dto.response.StaffCardResponse;
import com.inventory.hr.service.HrAuditService.AuditEntry;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.StaffCards;
import com.inventory.hr.utils.constants.HrMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Printed QR cards for staff without a phone. The web prints them (ADD_EDIT_EMPLOYEES); in the Team
 * app a manager (MARK_ATTENDANCE) scans one, sees whose it is, and confirms.
 *
 * <p>The card is not proof of who is standing there: the manager is. So a scan stores nothing, the
 * confirmation stores one punch with source {@link PunchSource#CARD} and the manager's user id, and
 * the day is then worked out exactly as for app punches ({@link PunchDayService}). The refusals are
 * those of every other check-in ({@link SelfCheckInService#refusal}), plus a day already marked by
 * hand, which a punch could not change.
 */
@Service
public class StaffCardService {

  static final String ENTITY = "EMPLOYEE";
  static final int MAX_CARDS = 100;
  static final String DEDUPE_PREFIX = "C:";

  private static final Pattern PUNCH_ID = Pattern.compile("[0-9a-fA-F-]{36}");

  @Autowired private HrPermissionGuard guard;

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private EmployeeRepository employeeRepository;

  @Autowired private PunchRepository punchRepository;

  @Autowired private HrSettingsService settingsService;

  @Autowired private SelfCheckInService selfCheckIn;

  @Autowired private PunchDayService punchDays;

  @Autowired private DevicePairingService pairingService;

  @Autowired private HrAuditService auditService;

  @Autowired private MetricsWrapper metrics;

  private final SecureRandom random = new SecureRandom();

  private Clock clock = Clock.systemUTC();

  /** Tests pin the clock. */
  void setClock(Clock clock) {
    this.clock = clock;
  }

  // ---- printing ------------------------------------------------------------------------------

  /** The cards of these current employees, by name; a first card is made for who has none. */
  public List<StaffCardResponse> cards(String userId, String shopId, List<String> employeeIds) {
    guard.require(userId, shopId, HrPermission.ADD_EDIT_EMPLOYEES);
    Set<String> ids = employeeIds == null ? Set.of() : new LinkedHashSet<>(employeeIds);
    ids.remove(null);
    if (ids.isEmpty() || ids.size() > MAX_CARDS) {
      throw new ValidationException("Pick 1 to " + MAX_CARDS + " people");
    }
    List<Employee> employees = activeEmployees(shopId, ids);
    if (employees.isEmpty()) {
      return List.of();
    }
    List<String> found = employees.stream().map(Employee::getId).toList();
    Map<String, String> secrets = secrets(shopId, found);
    if (secrets.size() < found.size()) {
      BulkOperations bulk =
          mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, StaffCard.class);
      for (String id : found) {
        if (!secrets.containsKey(id)) {
          // only on insert, so two people printing at once get the same card
          bulk.upsert(cardKey(shopId, id), new Update()
              .setOnInsert("secret", StaffCards.newSecret(random))
              .setOnInsert("createdAt", now()));
        }
      }
      bulk.execute();
      secrets = secrets(shopId, found);
    }
    String shopName = pairingService.shopName(shopId);
    List<StaffCardResponse> cards = new ArrayList<>();
    for (Employee e : employees) {
      cards.add(card(e, secrets.get(e.getId()), shopName));
    }
    return cards;
  }

  /** A lost card: the old one stops working at once. */
  public StaffCardResponse replace(String userId, String shopId, String employeeId) {
    guard.require(userId, shopId, HrPermission.ADD_EDIT_EMPLOYEES);
    Employee employee = employeeRepository.findByShopIdAndId(shopId, employeeId)
        .filter(e -> e.getStatus() == EmployeeStatus.ACTIVE)
        .orElseThrow(() -> new ResourceNotFoundException("Employee", "id", employeeId));
    String secret = StaffCards.newSecret(random);
    Instant now = now();
    mongoTemplate.upsert(cardKey(shopId, employeeId), new Update().set("secret", secret)
        .set("replacedAt", now).setOnInsert("createdAt", now), StaffCard.class);
    auditService.record(new AuditEntry(shopId, userId, HrAuditAction.STAFF_CARD_REPLACED, ENTITY,
        employeeId, employeeId, null, null, null, null, null));
    return card(employee, secret, pairingService.shopName(shopId));
  }

  // ---- scanning ------------------------------------------------------------------------------

  /** Whose card this is and what confirming would do. Stores nothing. */
  public ScannedStaffCardResponse scan(String userId, String shopId, String card) {
    guard.require(userId, shopId, HrPermission.MARK_ATTENDANCE);
    Employee employee = employeeOf(shopId, card);
    Instant now = now();
    HrSettings settings = settingsService.effectiveSettings(shopId);
    String day = HrDateUtils.format(WorkDates.workDate(now, settings, employee));
    BaseException refusal = refusal(shopId, employee, settings, day);
    return response(employee, derive(shopId, employee, settings, day), now, null,
        refusal != null ? refusal.getMessage() : null);
  }

  /**
   * Stores the confirmed check-in or check-out at the server's time. A resend of the same {@code
   * punchId} answers the stored punch again.
   */
  public ScannedStaffCardResponse punch(String userId, String shopId,
      PunchStaffCardRequest request) {
    guard.require(userId, shopId, HrPermission.MARK_ATTENDANCE);
    if (request.getDirection() == null) {
      throw new ValidationException("direction is required");
    }
    if (request.getPunchId() == null || !PUNCH_ID.matcher(request.getPunchId()).matches()) {
      throw new ValidationException("punchId must be a UUID");
    }
    Employee employee = employeeOf(shopId, request.getCard());
    HrSettings settings = settingsService.effectiveSettings(shopId);
    Instant now = now();
    List<Punch> recent = recentPunches(shopId, employee.getId(), now);
    Optional<Punch> resend = withPunchId(recent, request.getPunchId());
    if (resend.isPresent()) {
      return stored(employee, settings, resend.get());
    }

    String day = HrDateUtils.format(WorkDates.workDate(now, settings, employee));
    BaseException refusal = refusal(shopId, employee, settings, day);
    if (refusal != null) {
      throw refusal;
    }
    // the same punches decide the direction and the position in the key, so a punch stored in
    // between cannot slip past both
    List<Punch> ofDay = recent.stream().filter(p -> day.equals(p.getLocalDate())).toList();
    if (PunchDayService.derive(ofDay, employee, day, settings).nextDirection()
        != request.getDirection()) {
      // somebody scanned the card, or the person used their phone, after this screen opened
      throw justChecked(employee, request.getDirection());
    }
    Punch punch = new Punch();
    punch.setShopId(shopId);
    punch.setEmployeeId(employee.getId());
    punch.setAt(now);
    punch.setLocalDate(day);
    punch.setSource(PunchSource.CARD);
    punch.setDirection(request.getDirection());
    punch.setDedupeKey(DEDUPE_PREFIX + employee.getId() + ":" + day + ":" + ofDay.size());
    punch.setPunchId(request.getPunchId());
    punch.setScannedByUserId(userId);
    punch.setCreatedAt(now);
    try {
      punchRepository.insert(punch);
    } catch (DuplicateKeyException taken) {
      // another confirmation landed between the read and this insert: this one resent, or another
      // manager's
      Punch same = withPunchId(recentPunches(shopId, employee.getId(), now), request.getPunchId())
          .orElseThrow(() -> justChecked(employee, request.getDirection()));
      return stored(employee, settings, same);
    }
    metrics.increment(HrMetricsConstants.ATTENDANCE_WRITES_TOTAL, 1,
        "module", HrMetricsConstants.MODULE, "operation", "staff_card");
    return stored(employee, settings, punch);
  }

  // ---- helpers -------------------------------------------------------------------------------

  /**
   * The punches a confirmation sent now can concern: today's and the two days before, because a
   * resend may arrive after midnight and a night shift's punch belongs to the day it began.
   */
  private List<Punch> recentPunches(String shopId, String employeeId, Instant now) {
    LocalDate today = now.atZone(HrDateUtils.ZONE).toLocalDate();
    return punchRepository.findRangeNewestFirst(shopId, employeeId,
        HrDateUtils.format(today.minusDays(2)), HrDateUtils.format(today));
  }

  private static Optional<Punch> withPunchId(List<Punch> punches, String punchId) {
    return punches.stream().filter(p -> punchId.equals(p.getPunchId())).findFirst();
  }

  private static BaseException justChecked(Employee employee, PunchDirection direction) {
    return new BaseException(ErrorCode.HR_CONCURRENT_UPDATE, employee.getName()
        + " was just checked " + (direction == PunchDirection.IN ? "in" : "out")
        + ". Scan the card again");
  }

  /** Works the day out again from every stored punch, this one included, and answers it. */
  private ScannedStaffCardResponse stored(Employee employee, HrSettings settings, Punch punch) {
    String shopId = employee.getShopId();
    PunchDayDeriver.Derived derived = derive(shopId, employee, settings, punch.getLocalDate());
    punchDays.writeDerived(shopId, employee, punch.getLocalDate(), settings, derived);
    return response(employee, derived, punch.getAt(), punch.getDirection(), null);
  }

  private PunchDayDeriver.Derived derive(String shopId, Employee employee, HrSettings settings,
      String day) {
    return PunchDayService.derive(punchDays.punchesOf(shopId, employee.getId(), day), employee,
        day, settings);
  }

  /** The common check-in refusals in words for the manager, then the hand-marked day. */
  private BaseException refusal(String shopId, Employee employee, HrSettings settings,
      String day) {
    LocalDate date = HrDateUtils.parseDate(day);
    BaseException refusal = selfCheckIn.refusal(PunchSource.CARD, shopId, null, false, settings,
        settings.getAttendanceCapture(), employee, date, day);
    if (refusal != null) {
      ErrorCode code = refusal.getErrorCode();
      return switch (code) {
        case HR_EMPLOYEE_NOT_EMPLOYED ->
            new BaseException(code, employee.getName() + " does not work here today");
        case HR_DAY_HAS_LEAVE ->
            new BaseException(code, employee.getName() + " is on approved leave today");
        default -> new BaseException(code, code.getMessage());
      };
    }
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("employeeId")
        .is(employee.getId()).and("date").is(day));
    query.fields().include("source");
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    AttendanceDay marked = mongoTemplate.findOne(query, AttendanceDay.class);
    return marked != null && !AttendanceSource.isDerived(marked.getSource())
        ? new BaseException(ErrorCode.HR_DAY_MARKED_BY_HAND,
            ErrorCode.HR_DAY_MARKED_BY_HAND.getMessage())
        : null;
  }

  /** One answer for every card that does not work, so a scan tells nothing about other shops. */
  private Employee employeeOf(String shopId, String card) {
    StaffCards.Scanned scanned = StaffCards.parse(card);
    return Optional.ofNullable(scanned)
        .flatMap(s -> employeeRepository.findByShopIdAndId(shopId, s.employeeId()))
        .filter(e -> e.getStatus() == EmployeeStatus.ACTIVE && StaffCards.matches(
            secrets(shopId, List.of(e.getId())).get(e.getId()), scanned.secret()))
        .orElseThrow(() -> new BaseException(ErrorCode.HR_CARD_NOT_VALID,
            ErrorCode.HR_CARD_NOT_VALID.getMessage()));
  }

  private List<Employee> activeEmployees(String shopId, Set<String> ids) {
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("_id").in(ids)
        .and("status").is(EmployeeStatus.ACTIVE)).with(Sort.by(Sort.Direction.ASC, "name"));
    query.fields().include("code", "name", "designation");
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    return mongoTemplate.find(query, Employee.class);
  }

  private static Query cardKey(String shopId, String employeeId) {
    return Query.query(Criteria.where("_id").is(employeeId).and("shopId").is(shopId));
  }

  /** The current card secret per employee id; nobody without a card is in the map. */
  private Map<String, String> secrets(String shopId, List<String> employeeIds) {
    Query query = Query.query(Criteria.where("_id").in(employeeIds).and("shopId").is(shopId));
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    return mongoTemplate.find(query, StaffCard.class).stream()
        .collect(Collectors.toMap(StaffCard::getId, StaffCard::getSecret));
  }

  private static StaffCardResponse card(Employee e, String secret, String shopName) {
    return new StaffCardResponse(e.getId(), e.getCode(), e.getName(), e.getDesignation(),
        shopName, StaffCards.qrPayload(e.getId(), secret));
  }

  private static ScannedStaffCardResponse response(Employee e, PunchDayDeriver.Derived derived,
      Instant at, PunchDirection punched, String reason) {
    return new ScannedStaffCardResponse(e.getId(), e.getCode(), e.getName(), e.getDesignation(),
        derived.nextDirection(), derived.sessions(), PunchDayDeriver.hhmm(at), punched, reason);
  }

  /** Whole seconds, like every stored punch. */
  private Instant now() {
    return Instant.ofEpochSecond(Instant.now(clock).getEpochSecond());
  }
}
