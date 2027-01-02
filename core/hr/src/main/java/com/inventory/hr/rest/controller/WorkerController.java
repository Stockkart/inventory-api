package com.inventory.hr.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.rest.dto.request.AbandonPairingRequest;
import com.inventory.hr.rest.dto.request.ClaimPairingRequest;
import com.inventory.hr.rest.dto.request.CompletePairingRequest;
import com.inventory.hr.rest.dto.request.CreateAttendanceRequestRequest;
import com.inventory.hr.rest.dto.request.CreateJoinRequestRequest;
import com.inventory.hr.rest.dto.request.LeaveDecisionRequest;
import com.inventory.hr.rest.dto.request.PayQueryRequest;
import com.inventory.hr.rest.dto.request.RequestLeaveRequest;
import com.inventory.hr.rest.dto.request.UpdateWorkerProfileRequest;
import com.inventory.hr.rest.dto.response.AttendanceRequestResponse;
import com.inventory.hr.rest.dto.response.WorkerNoticeResponse;
import com.inventory.hr.rest.dto.response.WorkerPayResponse;
import com.inventory.hr.rest.dto.response.WorkerPayslipResponse;
import com.inventory.hr.rest.dto.response.ClaimPairingResponse;
import com.inventory.hr.rest.dto.response.HrAccountNotificationsResponse;
import com.inventory.hr.rest.dto.response.JoinRequestSelfResponse;
import com.inventory.hr.rest.dto.response.LeavePreviewResponse;
import com.inventory.hr.rest.dto.response.LeaveRequestResponse;
import com.inventory.hr.rest.dto.response.MyLeaveResponse;
import com.inventory.hr.rest.dto.response.MyPayslipResponse;
import com.inventory.hr.rest.dto.response.PairingBootstrapResponse;
import com.inventory.hr.rest.dto.response.ProfileChangeRequestResponse;
import com.inventory.hr.rest.dto.response.PunchResponse;
import com.inventory.hr.rest.dto.response.ShopLookupResponse;
import com.inventory.hr.rest.dto.response.WorkerProfileResponse;
import com.inventory.hr.rest.dto.response.WorkerStateResponse;
import com.inventory.hr.rest.dto.response.WorkerTimesheetResponse;
import com.inventory.hr.service.AppRateLimiter;
import com.inventory.hr.service.AttendanceRequestService;
import com.inventory.hr.service.NoticeService;
import com.inventory.hr.service.TeamAccessService;
import com.inventory.hr.service.WorkerPayService;
import com.inventory.hr.service.WorkerJoinService;
import com.inventory.hr.service.WorkerPairingService;
import com.inventory.hr.service.WorkerSelfService;
import com.inventory.hr.service.WorkerStateService;
import com.inventory.hr.utils.HrFileResponses;
import com.inventory.hr.utils.HrRequestUtils;
import com.inventory.hr.validation.JoinRequestInboxValidator;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Everything the Stockkart Team app does with its login, {@code /api/v1/hr/worker/**}
 * (worker-app design DD3, "Worker endpoints"). On the Bearer chain: {@code AuthenticationInterceptor}
 * sets the caller; {@code RbacModuleInterceptor} skips this prefix like {@code /hr/me} because a
 * WORKER membership resolves to every module off (DD5); {@code PlanExpiryInterceptor} exempts it so
 * a worker's Home keeps working while the shop's plan is expired. {@code WorkerCredentialInterceptor}
 * runs ahead of all three and refuses a request that also carries a device-envelope header (R9.1).
 *
 * <p>Every handler derives the account from the token ({@link HrRequestUtils#requireUserId}) and
 * never reads an employee, shop or user id from the path, query or body (R8.4, R11.2); the one
 * exception is the shop the worker picked for a join request, which names a shop, not a person.
 * Every handler but {@code GET /me} first applies {@link WorkerSelfService#requireWorkerAccess}:
 * a staff account without an employee gets {@code HR_WORKER_ONLY} everywhere else (R5.6). The bell
 * routes apply {@link WorkerSelfService#requireBellAccess} instead, which also lets an owner or
 * manager with a Team section through (team-app-manager R6.1).
 *
 * <p>This controller adds the request-shape checks (400s) and nothing else; every business refusal
 * is a service's and keeps its own code so the app shows the message word for word. The pairing
 * handshake is the only one (worker-app DD4): it takes the HR-module bodies and runs under the
 * per-installation lockout ({@link AppRateLimiter#guardCodeAttempt}, HR R2.5).
 */
@RestController
@RequestMapping("/api/v1/hr/worker")
@Latency(module = "hr")
@RecordRequestRate(module = "hr")
@RecordStatusCodes(module = "hr")
public class WorkerController {

  static final int MAX_EMAIL_LENGTH = 254;

  @Autowired private WorkerStateService stateService;

  @Autowired private WorkerJoinService joinService;

  @Autowired private WorkerPairingService pairingService;

  @Autowired private WorkerSelfService selfService;

  @Autowired private AttendanceRequestService requestService;

  @Autowired private NoticeService noticeService;

  @Autowired private WorkerPayService payService;

  @Autowired private AppRateLimiter rateLimiter;

  @Autowired private JoinRequestInboxValidator validator;

  // ---- state (R6.1, R3.10, R10.1) -----------------------------------------------------------------

  /** The one answer the app routes on. Any role: a staff account without an employee is told so. */
  @GetMapping("/me")
  public ResponseEntity<ApiResponse<WorkerStateResponse>> me(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(stateService.state(user(request))));
  }

  // ---- join flow (R3.2–R3.8) ------------------------------------------------------------------

  /** The shops an owner e-mail owns; an empty list for every kind of miss (R3.3, R11.4). 10/h. */
  @GetMapping("/shops")
  public ResponseEntity<ApiResponse<ShopLookupResponse>> lookupShops(
      @RequestParam(required = false) String ownerEmail, HttpServletRequest request) {
    String userId = worker(request);
    if (!StringUtils.hasText(ownerEmail)) {
      throw new ValidationException("ownerEmail is required");
    }
    if (ownerEmail.length() > MAX_EMAIL_LENGTH) {
      throw new ValidationException("ownerEmail must be at most " + MAX_EMAIL_LENGTH
          + " characters");
    }
    return ResponseEntity.ok(ApiResponse.success(joinService.lookupShops(userId, ownerEmail)));
  }

  /** "Yes, this is my shop" (R3.4, R3.7): one pending request per account, 5 a day. */
  @PostMapping("/join-requests")
  public ResponseEntity<ApiResponse<JoinRequestSelfResponse>> createJoinRequest(
      @RequestBody(required = false) CreateJoinRequestRequest body, HttpServletRequest request) {
    String userId = worker(request);
    if (body == null || !StringUtils.hasText(body.getShopId())) {
      throw new ValidationException("shopId is required");
    }
    return ResponseEntity.ok(ApiResponse.success(
        joinService.create(userId, body.getShopId().trim())));
  }

  /** "Withdraw request" (R3.6): own, Pending only. */
  @PostMapping("/join-requests/{id}/withdraw")
  public ResponseEntity<ApiResponse<JoinRequestSelfResponse>> withdraw(
      @PathVariable String id, HttpServletRequest request) {
    String userId = worker(request);
    validator.requireObjectId(id, "id");
    return ResponseEntity.ok(ApiResponse.success(joinService.withdraw(userId, id.trim())));
  }

  // ---- pairing with a login (R7.2–R7.5): the only handshake (DD4) ----------------------------

  /**
   * Step one of the handshake with the caller's identity (R7.2, R7.3): the code must be for the
   * caller's own employee. The HR-module body and lockout.
   */
  @PostMapping("/pairings/claim")
  public ResponseEntity<ApiResponse<ClaimPairingResponse>> claim(
      @RequestBody(required = false) ClaimPairingRequest body, HttpServletRequest request) {
    String userId = worker(request);
    AttendanceAppController.validate(body);
    ClaimPairingResponse response = rateLimiter.guardCodeAttempt(body.getInstallationId(),
        () -> pairingService.claim(userId, body));
    return ResponseEntity.ok(ApiResponse.success(response));
  }

  /** Step two, "I agree", with the caller's identity (R7.2, R7.3). */
  @PostMapping("/pairings/complete")
  public ResponseEntity<ApiResponse<PairingBootstrapResponse>> complete(
      @RequestBody(required = false) CompletePairingRequest body, HttpServletRequest request) {
    String userId = worker(request);
    AttendanceAppController.validate(body);
    PairingBootstrapResponse response = rateLimiter.guardCodeAttempt(body.getInstallationId(),
        () -> pairingService.complete(userId, body));
    return ResponseEntity.ok(ApiResponse.success(response));
  }

  /** "No, this isn't me" or "Don't agree" from the signed-in app. Idempotent. */
  @PostMapping("/pairings/abandon")
  public ResponseEntity<ApiResponse<Map<String, Boolean>>> abandon(
      @RequestBody(required = false) AbandonPairingRequest body, HttpServletRequest request) {
    String userId = worker(request);
    if (body == null || !StringUtils.hasText(body.getClaimToken())) {
      throw new ValidationException("claimToken is required");
    }
    pairingService.abandon(userId, body.getClaimToken());
    return ResponseEntity.ok(ApiResponse.success(Map.of("abandoned", true)));
  }

  // ---- history (R7.9, R8.4) -------------------------------------------------------------------

  /**
   * The History module: the caller's own punches whose day lies in {@code [from, to]}, newest first,
   * at most 31 days; the last 31 including today when the range is left out. The employee is the
   * token's, never a query parameter's.
   */
  @GetMapping("/punches")
  public ResponseEntity<ApiResponse<List<PunchResponse>>> punches(
      @RequestParam(required = false) String from,
      @RequestParam(required = false) String to,
      HttpServletRequest request) {
    String userId = worker(request);
    AttendanceAppController.requireDateShape("from", from);
    AttendanceAppController.requireDateShape("to", to);
    return ResponseEntity.ok(ApiResponse.success(selfService.punches(userId,
        from != null ? from.trim() : null, to != null ? to.trim() : null)));
  }

  /** The Timesheet: the caller's own month from the shop's register; default the current month. */
  @GetMapping("/attendance")
  public ResponseEntity<ApiResponse<WorkerTimesheetResponse>> timesheet(
      @RequestParam(required = false) String period, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(
        selfService.timesheet(worker(request), period != null ? period.trim() : null)));
  }

  // ---- profile (R8.1, R8.2) -------------------------------------------------------------------

  @GetMapping("/profile")
  public ResponseEntity<ApiResponse<WorkerProfileResponse>> profile(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(selfService.profile(worker(request))));
  }

  /**
   * "Edit details" (R8.2): with a linked employee the name and phone go to approval and the answer
   * carries {@code pendingChange} (team-app-fixes R10); without one the account changes at once.
   */
  @PutMapping("/profile")
  public ResponseEntity<ApiResponse<WorkerProfileResponse>> updateProfile(
      @RequestBody(required = false) UpdateWorkerProfileRequest body,
      HttpServletRequest request) {
    String userId = worker(request);
    if (body == null) {
      throw new ValidationException("A request body is required");
    }
    return ResponseEntity.ok(ApiResponse.success(
        selfService.updateProfile(userId, body.getName(), body.getPhone())));
  }

  /** The name/phone change waiting for approval; {@code data} is null when none waits. */
  @GetMapping("/profile/change-request")
  public ResponseEntity<ApiResponse<ProfileChangeRequestResponse>> profileChange(
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(
        selfService.profileChange(worker(request)).orElse(null)));
  }

  /** Take back the waiting name/phone change (team-app-fixes R10.1). */
  @PostMapping("/profile/change-request/withdraw")
  public ResponseEntity<ApiResponse<ProfileChangeRequestResponse>> withdrawProfileChange(
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(
        selfService.withdrawProfileChange(worker(request))));
  }

  // ---- Leave this shop (R5.3) -----------------------------------------------------------------

  /** Exits the caller's own employee today, as {@code self}; answers the new state. */
  @PostMapping("/leave")
  public ResponseEntity<ApiResponse<WorkerStateResponse>> leave(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(selfService.leave(worker(request))));
  }

  // ---- leave requests (team-app-requests-notices R1) -----------------------------------------
  // Not to be confused with POST /leave above, which means leaving the shop.

  /** Own balances for the leave year (default: the current one) and own requests, newest first. */
  @GetMapping("/leave-requests")
  public ResponseEntity<ApiResponse<MyLeaveResponse>> myLeave(
      @RequestParam(required = false) String year, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(selfService.myLeave(worker(request), year)));
  }

  /** Working days and balance left for a leave the caller is about to ask for. */
  @GetMapping("/leave-requests/preview")
  public ResponseEntity<ApiResponse<LeavePreviewResponse>> previewLeave(
      @RequestParam(required = false) String leaveTypeId,
      @RequestParam(required = false) String from, @RequestParam(required = false) String to,
      @RequestParam(required = false) Boolean halfDay, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(
        selfService.previewLeave(worker(request), leaveTypeId, from, to, halfDay)));
  }

  /** Ask for leave: PENDING until an approver decides. */
  @PostMapping("/leave-requests")
  public ResponseEntity<ApiResponse<LeaveRequestResponse>> requestLeave(
      @RequestBody(required = false) RequestLeaveRequest body, HttpServletRequest request) {
    String userId = worker(request);
    if (body == null) {
      throw new ValidationException("Leave details are required");
    }
    return ResponseEntity.ok(ApiResponse.success(selfService.requestLeave(userId, body)));
  }

  /**
   * Cancel an own pending request, or ask to cancel an approved one: the answer's status is then
   * {@code CANCEL_REQUESTED} and the leave stays approved until an approver decides.
   */
  @PostMapping("/leave-requests/{id}/cancel")
  public ResponseEntity<ApiResponse<LeaveRequestResponse>> cancelLeave(@PathVariable String id,
      @RequestBody(required = false) LeaveDecisionRequest body, HttpServletRequest request) {
    String userId = worker(request);
    validator.requireObjectId(id, "id");
    return ResponseEntity.ok(ApiResponse.success(selfService.cancelLeave(userId, id.trim(),
        body != null ? body.getNote() : null)));
  }

  /** Take back an own cancellation request while it waits (team-app-fixes R8.5). */
  @PostMapping("/leave-requests/{id}/cancel/withdraw")
  public ResponseEntity<ApiResponse<LeaveRequestResponse>> withdrawLeaveCancel(
      @PathVariable String id, HttpServletRequest request) {
    String userId = worker(request);
    validator.requireObjectId(id, "id");
    return ResponseEntity.ok(ApiResponse.success(
        selfService.withdrawLeaveCancel(userId, id.trim())));
  }

  // ---- attendance requests (team-app-requests-notices R2) -----------------------------------

  /** Own requests of the last 31 days, newest first. */
  @GetMapping("/attendance-requests")
  public ResponseEntity<ApiResponse<List<AttendanceRequestResponse>>> myAttendanceRequests(
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(requestService.listOwn(worker(request))));
  }

  /** Ask a manager to mark today or one of the last 7 days. */
  @PostMapping("/attendance-requests")
  public ResponseEntity<ApiResponse<AttendanceRequestResponse>> askAttendance(
      @RequestBody(required = false) CreateAttendanceRequestRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(requestService.create(worker(request), body)));
  }

  /** Withdraw an own waiting request. */
  @PostMapping("/attendance-requests/{id}/withdraw")
  public ResponseEntity<ApiResponse<AttendanceRequestResponse>> withdrawAttendance(
      @PathVariable String id, HttpServletRequest request) {
    String userId = worker(request);
    validator.requireObjectId(id, "id");
    return ResponseEntity.ok(ApiResponse.success(requestService.withdraw(userId, id.trim())));
  }

  // ---- notices (team-app-requests-notices R3.3) ----------------------------------------------

  /** The newest 50 active notices sent to the caller, newest first. */
  @GetMapping("/notices")
  public ResponseEntity<ApiResponse<List<WorkerNoticeResponse>>> notices(
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(noticeService.listOwn(worker(request))));
  }

  /** The caller opened a notice. */
  @PostMapping("/notices/{id}/read")
  public ResponseEntity<ApiResponse<Map<String, Boolean>>> readNotice(@PathVariable String id,
      HttpServletRequest request) {
    String userId = worker(request);
    validator.requireObjectId(id, "id");
    noticeService.markRead(userId, id.trim());
    return ResponseEntity.ok(ApiResponse.success(Map.of("read", true)));
  }

  // ---- my pay (team-app-pay) -------------------------------------------------------------------

  /** Salary, PF/ESI ids, advance, the days so far this salary month and the month under review. */
  @GetMapping("/pay")
  public ResponseEntity<ApiResponse<WorkerPayResponse>> pay(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(payService.pay(worker(request))));
  }

  /** The caller's finalised months, newest first. */
  @GetMapping("/payslips")
  public ResponseEntity<ApiResponse<List<MyPayslipResponse>>> payslips(
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(payService.payslips(worker(request))));
  }

  /** One finalised payslip of the caller; 404 for any other line. */
  @GetMapping("/payslips/{lineId}")
  public ResponseEntity<ApiResponse<WorkerPayslipResponse>> payslip(@PathVariable String lineId,
      HttpServletRequest request) {
    String userId = worker(request);
    validator.requireObjectId(lineId, "lineId");
    return ResponseEntity.ok(ApiResponse.success(payService.payslip(userId, lineId.trim())));
  }

  /** The same PDF as the web; 404 unless the caller's own finalised line. */
  @GetMapping("/payslips/{lineId}/pdf")
  public ResponseEntity<byte[]> payslipPdf(@PathVariable String lineId,
      HttpServletRequest request) {
    String userId = worker(request);
    validator.requireObjectId(lineId, "lineId");
    return HrFileResponses.attachment(payService.payslipPdf(userId, lineId.trim()));
  }

  /** "Something looks wrong" about the month under review, to the payroll people (5 a day). */
  @PostMapping("/pay-queries")
  public ResponseEntity<ApiResponse<Map<String, Boolean>>> payQuery(
      @RequestBody(required = false) PayQueryRequest body, HttpServletRequest request) {
    payService.query(worker(request), body);
    return ResponseEntity.ok(ApiResponse.success(Map.of("sent", true)));
  }

  // ---- notifications (R10.1; team-app-manager R6) ----------------------------------------------

  /**
   * The account's rows across shops, unread first then newest, at most 20; for an owner or
   * manager with a Team section also the shop's approver rows they may see. Such a staff account
   * passes here even without an employee (team-app-manager R6.1).
   */
  @GetMapping("/notifications")
  public ResponseEntity<ApiResponse<HrAccountNotificationsResponse>> notifications(
      HttpServletRequest request) {
    String userId = user(request);
    Optional<TeamAccessService.TeamAccess> team = selfService.requireBellAccess(userId);
    return ResponseEntity.ok(ApiResponse.success(selfService.notifications(userId, team)));
  }

  /**
   * Marks every row the bell lists read (team-app-fixes R2.3, team-app-manager R6.2); answers how
   * many.
   */
  @PostMapping("/notifications/read-all")
  public ResponseEntity<ApiResponse<Map<String, Long>>> markAllRead(HttpServletRequest request) {
    String userId = user(request);
    Optional<TeamAccessService.TeamAccess> team = selfService.requireBellAccess(userId);
    return ResponseEntity.ok(ApiResponse.success(Map.of("marked",
        selfService.markAllRead(userId, team))));
  }

  /** Marks one row the bell lists read: the caller's own, or an approver row it may see. */
  @PostMapping("/notifications/{id}/read")
  public ResponseEntity<ApiResponse<Map<String, Boolean>>> markRead(
      @PathVariable String id, HttpServletRequest request) {
    String userId = user(request);
    Optional<TeamAccessService.TeamAccess> team = selfService.requireBellAccess(userId);
    validator.requireObjectId(id, "id");
    selfService.markRead(userId, id.trim(), team);
    return ResponseEntity.ok(ApiResponse.success(Map.of("read", true)));
  }

  // ---- helpers --------------------------------------------------------------------------------

  /** The caller, from the attribute {@code AuthenticationInterceptor} set; never from the request. */
  private static String user(HttpServletRequest request) {
    return HrRequestUtils.requireUserId(request);
  }

  /** The caller, after the "who may do what" rule for staff accounts without an employee. */
  private String worker(HttpServletRequest request) {
    String userId = user(request);
    selfService.requireWorkerAccess(userId);
    return userId;
  }
}
