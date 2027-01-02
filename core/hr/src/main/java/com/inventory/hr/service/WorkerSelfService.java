package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.api.port.ShopNamePort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.PunchFlag;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.PunchRepository;
import com.inventory.hr.rest.dto.request.RequestLeaveRequest;
import com.inventory.hr.rest.dto.response.HrAccountNotificationsResponse;
import com.inventory.hr.rest.dto.response.LeavePreviewResponse;
import com.inventory.hr.rest.dto.response.LeaveRequestResponse;
import com.inventory.hr.rest.dto.response.MonthRegisterResponse;
import com.inventory.hr.rest.dto.response.MyLeaveResponse;
import com.inventory.hr.rest.dto.response.PairingStateResponse;
import com.inventory.hr.rest.dto.response.PunchResponse;
import com.inventory.hr.rest.dto.response.ProfileChangeRequestResponse;
import com.inventory.hr.rest.dto.response.WorkerProfileResponse;
import com.inventory.hr.rest.dto.response.WorkerStateResponse;
import com.inventory.hr.rest.dto.response.WorkerTimesheetResponse;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.user.api.WorkerAccounts.AccountView;
import com.inventory.user.api.WorkerAccounts;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * The signed-in worker's own data (worker-app R5.3, R5.6, R7.9, R8.1, R8.2, R8.4, R10.1, R11.2;
 * design DD3, Property 18): history, profile, profile edit, Leave this shop and notifications, every
 * one derived from the Bearer token's account and never from an employee or shop id in the request.
 *
 * <p>{@link #requireWorkerAccess} is the "who may do what" row for a staff account without an
 * employee (design table): {@code GET /me} answers {@code STAFF_NO_EMPLOYEE}, everything else under
 * {@code /hr/worker} answers {@code HR_WORKER_ONLY}. A WORKER account, and a staff account with a
 * linked ACTIVE employee, pass.
 *
 * <p>The history read is the HR-module self-service rule (R4.10, R8.9) over the linked employee
 * rather than a pairing: the same 31-day window, newest first, the same directions by order, and
 * it includes punches made before the account was linked because they belong to the same employee
 * (R7.9). {@code AppPunchService} is left as the design lists it: unchanged.
 */
@Service
public class WorkerSelfService {

  /** The account inbox page the app reads (R10.1); the notification service clamps to its max. */
  static final int NOTIFICATIONS_LIMIT = 20;

  @Autowired private WorkerAccounts workerAccounts;

  @Autowired private EmployeeRepository employeeRepository;

  @Autowired private PunchRepository punchRepository;

  @Autowired private EmployeeService employeeService;

  @Autowired private DevicePairingService pairingService;

  @Autowired private WorkerPairingService workerPairingService;

  @Autowired private WorkerStateService stateService;

  @Autowired private HrNotificationService notificationService;

  @Autowired private ShopNamePort shopNamePort;

  @Autowired private HrSelfService hrSelfService;

  @Autowired private ProfileChangeService profileChangeService;

  @Autowired private TeamAccessService teamAccessService;

  @Autowired private AttendanceService attendanceService;

  private Clock clock = Clock.systemUTC();

  /** Tests pin the clock. */
  void setClock(Clock clock) {
    this.clock = clock;
  }

  // ---- who may do what ------------------------------------------------------------------------

  /**
   * Lets a WORKER account, or a staff account with a linked ACTIVE employee, through; refuses a
   * staff account with no employee anywhere (R5.6).
   *
   * @return the account
   * @throws AuthenticationException {@code UNAUTHORIZED} when there is no such account
   * @throws BaseException {@code HR_WORKER_ONLY} for a staff account without an employee
   */
  /**
   * The bell's "who may do what" (team-app-manager R6.1): {@link #requireWorkerAccess}, except
   * that a staff account with a Team section passes too, employee or not, and its Team section
   * comes back so the bell can add the approver rows it may see. A WORKER account reads nothing
   * more than {@link #requireWorkerAccess} does.
   *
   * @return the Team section; empty for a WORKER account and for staff without one
   * @throws AuthenticationException {@code UNAUTHORIZED} when there is no such account
   * @throws BaseException {@code HR_WORKER_ONLY} for a staff account with neither an employee
   *     nor a Team section
   */
  public Optional<TeamAccessService.TeamAccess> requireBellAccess(String userId) {
    AccountView account = account(userId);
    if (account.worker()) {
      return Optional.empty();
    }
    Optional<TeamAccessService.TeamAccess> team = teamAccessService.of(account);
    if (team.isEmpty()) {
      requireLinkedEmployee(userId);
    }
    return team;
  }

  public AccountView requireWorkerAccess(String userId) {
    AccountView account = account(userId);
    if (account.worker()) {
      return account;
    }
    requireLinkedEmployee(userId);
    return account;
  }

  /** {@code HR_WORKER_ONLY} unless the staff account has a linked ACTIVE employee (R5.6). */
  private void requireLinkedEmployee(String userId) {
    List<Employee> linked = employeeRepository.findByUserIdAndStatus(userId, EmployeeStatus.ACTIVE);
    if (linked == null || linked.isEmpty()) {
      throw new BaseException(ErrorCode.HR_WORKER_ONLY, ErrorCode.HR_WORKER_ONLY.getMessage());
    }
  }

  // ---- history (R7.9, R8.4) -------------------------------------------------------------------

  /**
   * The caller's own punches whose day lies in {@code [from, to]}, newest first, with {@code
   * counted} always true; at most {@value AppPunchService#HISTORY_MAX_DAYS} days, the
   * last 31 including today when the range is left out. The employee is the caller's linked ACTIVE
   * one (R8.4); punches from before the link are included (R7.9).
   *
   * @throws BaseException {@code HR_WORKER_NOT_ACTIVE} when the caller has no linked ACTIVE employee
   * @throws ValidationException for a malformed or too wide range
   */
  public List<PunchResponse> punches(String userId, String from, String to) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    LocalDate today = today(Instant.now(clock));
    LocalDate toDate = StringUtils.hasText(to) ? requireDate(to, "to") : today;
    LocalDate fromDate = StringUtils.hasText(from) ? requireDate(from, "from")
        : toDate.minusDays(AppPunchService.HISTORY_MAX_DAYS - 1);
    if (fromDate.isAfter(toDate)) {
      throw new ValidationException("from must not be after to");
    }
    if (fromDate.plusDays(AppPunchService.HISTORY_MAX_DAYS - 1).isBefore(toDate)) {
      throw new ValidationException(
          "The range may cover at most " + AppPunchService.HISTORY_MAX_DAYS + " days");
    }
    String shopId = mine.getShopId();
    String employeeId = mine.getId();
    List<Punch> punches = punchRepository.findRangeNewestFirst(shopId, employeeId,
        HrDateUtils.format(fromDate), HrDateUtils.format(toDate));

    // directions are decided per day; the work end plays no part in them
    Map<String, List<Punch>> byDay = new LinkedHashMap<>();
    for (Punch p : punches) {
      if (p.getLocalDate() != null) {
        byDay.computeIfAbsent(p.getLocalDate(), x -> new ArrayList<>()).add(p);
      }
    }
    Map<String, PunchDayDeriver.Derived> derivedByDay = new HashMap<>();
    for (Map.Entry<String, List<Punch>> e : byDay.entrySet()) {
      LocalDate day = HrDateUtils.parseDate(e.getKey());
      PunchDayDeriver.Derived derived =
          PunchDayDeriver.derive(e.getValue(), day, day, LocalTime.MIN, null);
      derivedByDay.put(e.getKey(), derived);
    }
    List<PunchResponse> rows = new ArrayList<>(punches.size());
    for (Punch p : punches) {
      if (!employeeId.equals(p.getEmployeeId())) {
        // defence in depth (R8.4, R11.2): the query is scoped, but never return another's punch
        continue;
      }
      rows.add(new PunchResponse(p.getId(), p.getEmployeeId(), p.getAt(),
          p.getAt() != null ? PunchDayDeriver.hhmm(p.getAt()) : null, p.getLocalDate(),
          p.getSource(), AppPunchService.direction(derivedByDay, p), p.getDistanceMetres(),
          p.getAccuracyMetres(), p.getFlags() != null ? List.copyOf(p.getFlags()) : List.of(),
          true, p.getDeviceModel()));
    }
    return rows;
  }

  /**
   * The Timesheet: the caller's own month as the shop's register has it, so a day a manager marked
   * shows here with the same status and times. The current month when {@code period} is left out.
   * Costs the month register's reads for one employee plus one punches read for the flags.
   *
   * @throws BaseException {@code HR_WORKER_NOT_ACTIVE} when the caller has no linked ACTIVE employee
   */
  public WorkerTimesheetResponse timesheet(String userId, String period) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    MonthRegisterResponse month = attendanceService.monthWithSessions(mine.getShopId(), mine,
        StringUtils.hasText(period) ? period : HrDateUtils.currentPeriod());
    WorkerTimesheetResponse response = new WorkerTimesheetResponse();
    response.setPeriod(month.getPeriod());
    if (month.getRows().isEmpty()) {
      return response;
    }
    List<String> dates = month.getDates();
    Map<String, Set<PunchFlag>> flags = new HashMap<>();
    for (Punch p : punchRepository.findRangeNewestFirst(mine.getShopId(), mine.getId(),
        dates.get(0), dates.get(dates.size() - 1))) {
      if (p.getFlags() != null) {
        flags.computeIfAbsent(p.getLocalDate(), x -> new TreeSet<>()).addAll(p.getFlags());
      }
    }
    MonthRegisterResponse.Row row = month.getRows().get(0);
    response.setTotals(row.getTotals());
    for (int i = 0; i < dates.size(); i++) {
      MonthRegisterResponse.Cell c = row.getCells().get(i);
      response.getDays().add(new WorkerTimesheetResponse.Day(dates.get(i), c.getStatus(),
          c.getOtherHalf(), Boolean.TRUE.equals(c.getFuture()), Boolean.TRUE.equals(c.getLate()),
          Boolean.TRUE.equals(c.getMissingCheckOut()), Boolean.TRUE.equals(c.getMarkedByHand()),
          c.getSessions() != null ? c.getSessions() : List.of(), c.getWorkedMinutes(),
          List.copyOf(flags.getOrDefault(dates.get(i), Set.of()))));
    }
    return response;
  }

  // ---- profile (R8.1, R8.2) -------------------------------------------------------------------

  /**
   * The Profile screen (R8.1): the account's name, phone, e-mail and photo URL, and, when the
   * account is linked to an ACTIVE employee, the shop name, employee code, join date, the
   * "profile requested" flag (R8.7) and whether the phone is paired. Never pay, bank or UPI (R11.2).
   */
  public WorkerProfileResponse profile(String userId) {
    return profile(account(userId));
  }

  /**
   * "Edit details" (R8.2; team-app-fixes R10). With a linked ACTIVE employee the name and phone
   * go to approval: the edit creates the employee's open change request or replaces its values,
   * nothing is applied yet, and the answer carries it as {@code pendingChange}
   * ({@link ProfileChangeService#submit}). An account without an employee has no one to approve,
   * so its own name and phone change at once, as before. Photos are not part of this call.
   *
   * @throws ValidationException when the name or phone breaks the rules; nothing is written
   */
  public WorkerProfileResponse updateProfile(String userId, String name, String phone) {
    requireUser(userId);
    Optional<Employee> mine = linkedActiveEmployee(userId);
    if (mine.isPresent()) {
      profileChangeService.submit(userId, mine.get(), name, phone);
      return profile(userId);
    }
    return profile(workerAccounts.updateProfile(userId, name, phone));
  }

  /** The caller's name/phone change waiting for approval; empty when none (R10.1). */
  public Optional<ProfileChangeRequestResponse> profileChange(String userId) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return profileChangeService.open(mine);
  }

  /** Takes back the caller's waiting name/phone change (R10.1). */
  public ProfileChangeRequestResponse withdrawProfileChange(String userId) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return profileChangeService.withdraw(userId, mine);
  }

  // ---- Leave this shop (R5.3) -----------------------------------------------------------------

  /**
   * "Leave this shop": the caller's linked ACTIVE employee becomes EXITED today, recorded as done
   * by {@code self}; the save unpairs the phone and ends the WORKER membership (R5.2). The answer
   * is the account's new state, which the app routes on (normally {@code NO_SHOP}).
   *
   * @throws BaseException {@code HR_WORKER_NOT_ACTIVE} when the caller has no linked ACTIVE employee
   */
  public WorkerStateResponse leave(String userId) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    employeeService.exitBySelf(mine.getShopId(), userId);
    return stateService.state(userId);
  }

  // ---- leave requests (team-app-requests-notices R1) -----------------------------------------

  /**
   * Leave from the Stockkart Team app: the same self-service calls as My HR ({@link HrSelfService},
   * hence the same {@code LeaveService} rules, balances, audit and approver notifications), for the
   * caller's linked ACTIVE employee's shop. The shop comes from the link, never from the request.
   *
   * @throws BaseException {@code HR_WORKER_NOT_ACTIVE} when the caller has no linked ACTIVE employee
   */
  public MyLeaveResponse myLeave(String userId, String year) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return hrSelfService.leave(mine.getShopId(), userId, year);
  }

  /** What a leave request would cost (working days, balance left) before it is sent. */
  public LeavePreviewResponse previewLeave(String userId, String leaveTypeId, String from,
      String to, Boolean halfDay) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return hrSelfService.previewLeave(mine.getShopId(), userId, leaveTypeId, from, to, halfDay);
  }

  /** A PENDING request; the shop's approvers are notified (web bell, live). */
  public LeaveRequestResponse requestLeave(String userId, RequestLeaveRequest request) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return hrSelfService.requestLeave(mine.getShopId(), userId, request);
  }

  /**
   * Cancels an own PENDING request, or asks to cancel an APPROVED one (team-app-fixes R8.2);
   * another employee's request is a 404.
   */
  public LeaveRequestResponse cancelLeave(String userId, String id, String note) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return hrSelfService.cancelLeave(mine.getShopId(), userId, id, note);
  }

  /** Takes back an own cancellation request; the leave stays approved (R8.5). */
  public LeaveRequestResponse withdrawLeaveCancel(String userId, String id) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return hrSelfService.withdrawLeaveCancel(mine.getShopId(), userId, id);
  }

  // ---- notifications (R10.1) ------------------------------------------------------------------

  /**
   * The account's rows across shops, unread first then newest, at most 20, and the unread count;
   * with a Team section ({@link #requireBellAccess}) also the shop's approver rows this person may
   * see (team-app-manager R6.1).
   */
  public HrAccountNotificationsResponse notifications(String userId,
      Optional<TeamAccessService.TeamAccess> team) {
    requireUser(userId);
    return team.isPresent()
        ? notificationService.listForAccount(userId, NOTIFICATIONS_LIMIT, team.get().shopId(),
            team.get().approverTypes())
        : notificationService.listForAccount(userId, NOTIFICATIONS_LIMIT);
  }

  /** Marks every row the bell lists read (own rows, plus approver rows with a Team section). */
  public long markAllRead(String userId, Optional<TeamAccessService.TeamAccess> team) {
    requireUser(userId);
    return team.isPresent()
        ? notificationService.markAllReadForAccount(userId, team.get().shopId(),
            team.get().approverTypes())
        : notificationService.markAllReadForAccount(userId);
  }

  /** Marks one row the bell lists read; 404 for any other row (team-app-manager R6.2). */
  public void markRead(String userId, String notificationId,
      Optional<TeamAccessService.TeamAccess> team) {
    requireUser(userId);
    if (team.isPresent()) {
      notificationService.markRead(userId, notificationId, team.get().shopId(),
          team.get().approverTypes());
    } else {
      notificationService.markRead(userId, notificationId);
    }
  }

  // ---- helpers --------------------------------------------------------------------------------

  private WorkerProfileResponse profile(AccountView account) {
    WorkerProfileResponse r = new WorkerProfileResponse();
    r.setName(account.name());
    r.setPhone(account.phone());
    r.setEmail(account.email());
    r.setPhotoUrl(workerAccounts.hasPhoto(account.userId())
        ? String.format(WorkerJoinService.PHOTO_URL, account.userId()) : null);
    r.setPairingState(PairingStateResponse.State.NOT_PAIRED);
    linkedActiveEmployee(account.userId()).ifPresent(e -> {
      String name = shopNamePort.getShopName(e.getShopId());
      r.setShopName(StringUtils.hasText(name) ? name : "your shop");
      r.setEmployeeCode(e.getCode());
      r.setJoinDate(HrDateUtils.effectiveJoinDateText(e));
      r.setProfileRequested(e.getProfileRequestedAt() != null);
      if (pairingService.activePairing(e.getShopId(), e.getId()).isPresent()) {
        r.setPairingState(PairingStateResponse.State.PAIRED);
      }
      profileChangeService.open(e).ifPresent(r::setPendingChange);
    });
    return r;
  }

  /** The caller's linked ACTIVE employee, or empty; the same choice rule as the pairing service. */
  private Optional<Employee> linkedActiveEmployee(String userId) {
    try {
      return Optional.of(workerPairingService.linkedActiveEmployee(userId));
    } catch (BaseException e) {
      if (e.getErrorCode() == ErrorCode.HR_WORKER_NOT_ACTIVE) {
        return Optional.empty();
      }
      throw e;
    }
  }

  private AccountView account(String userId) {
    requireUser(userId);
    return workerAccounts.account(userId).orElseThrow(WorkerSelfService::notAuthenticated);
  }

  private static LocalDate requireDate(String value, String field) {
    LocalDate date = HrDateUtils.parseDate(value);
    if (date == null) {
      throw new ValidationException(field + " must be a date like 2025-04-07");
    }
    return date;
  }

  private static LocalDate today(Instant at) {
    return at.atZone(HrDateUtils.ZONE).toLocalDate();
  }

  private static void requireUser(String userId) {
    if (!StringUtils.hasText(userId)) {
      throw notAuthenticated();
    }
  }

  private static AuthenticationException notAuthenticated() {
    return new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated");
  }
}
