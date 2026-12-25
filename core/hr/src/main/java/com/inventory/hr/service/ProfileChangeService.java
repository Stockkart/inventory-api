package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.hr.api.port.ShopNamePort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.ProfileChangeRequest;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import com.inventory.hr.domain.repository.ProfileChangeRequestRepository;
import com.inventory.hr.rest.dto.response.ProfileChangeRequestResponse;
import com.inventory.hr.validation.EmployeeValidator;
import com.inventory.user.api.WorkerAccounts;
import com.inventory.user.api.WorkerAccounts.AccountView;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import lombok.extern.slf4j.Slf4j;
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
 * Name and phone changes from the Stockkart Team app go to approval (team-app-fixes R10, D10).
 * A worker's edit creates the employee's one open request, or replaces the values of the open one
 * (R10.2), and the shop's ADD_EDIT_EMPLOYEES holders are notified. Approving writes the account
 * and the employee in one {@link MongoTx} transaction ({@code profile_change_approve}) and clears
 * the manager's "please complete your profile" flag (R10.4); rejecting keeps the old values. The
 * worker is notified either way and may withdraw the request while it waits.
 *
 * <p>Photos are not part of this: they still change at once.
 */
@Slf4j
@Service
public class ProfileChangeService {

  static final int MAX_LIST = 100;
  static final int MAX_NOTE = 500;

  @Autowired private ProfileChangeRequestRepository repository;

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private MongoTx mongoTx;

  @Autowired private HrPermissionGuard guard;

  @Autowired private WorkerAccounts workerAccounts;

  @Autowired private EmployeeService employeeService;

  @Autowired private EmployeeValidator validator;

  @Autowired private HrNotificationService notificationService;

  @Autowired private ShopNamePort shopNamePort;

  @Autowired private HrQueryRunner queryRunner;

  // ---- worker --------------------------------------------------------------------------------

  /**
   * The worker's edit (R10.1–R10.2). A blank name means "keep my name", as on the account. When
   * the values equal the employee's and the account's, nothing is asked and any open request is
   * withdrawn (the worker went back to what is stored).
   *
   * @param mine the caller's linked ACTIVE employee
   * @return the open request after the edit; empty when there is nothing to approve
   * @throws ValidationException when the name or phone breaks the R1.2 rules; nothing is written
   */
  public Optional<ProfileChangeRequestResponse> submit(String userId, Employee mine, String name,
      String phone) {
    AccountView account = workerAccounts.account(userId)
        .orElseThrow(() -> new ResourceNotFoundException("User", "userId", userId));
    String wanted = StringUtils.hasText(name) ? name : account.name();
    EmployeeValidator.SelfDetails details = validator.validateSelfDetails(wanted, phone);
    String shopId = mine.getShopId();
    ProfileChangeRequest.Details requested =
        new ProfileChangeRequest.Details(details.name(), details.phone());
    ProfileChangeRequest.Details before =
        new ProfileChangeRequest.Details(mine.getName(), mine.getPhone());
    if (sameAs(requested, before) && sameAs(requested,
        new ProfileChangeRequest.Details(account.name(), account.phone()))) {
      withdrawOpen(shopId, mine.getId(), userId);
      return Optional.empty();
    }
    Instant now = Instant.now();
    ProfileChangeRequest saved = replaceOpen(shopId, mine.getId(), requested, before, now);
    if (saved == null) {
      ProfileChangeRequest fresh = new ProfileChangeRequest(null, shopId, mine.getId(), userId,
          requested, before, ProfileChangeStatus.PENDING, now, now, null, null, null);
      try {
        saved = repository.insert(fresh);
      } catch (DuplicateKeyException e) {
        // another edit opened the request between our two steps: replace its values instead
        saved = replaceOpen(shopId, mine.getId(), requested, before, now);
        if (saved == null) {
          throw new BaseException(ErrorCode.HR_CONCURRENT_UPDATE,
              ErrorCode.HR_CONCURRENT_UPDATE.getMessage());
        }
      }
    }
    notificationService.notifyProfileChange(shopId, null,
        HrNotificationType.PROFILE_CHANGE_REQUESTED, saved.getId(),
        WorkerNotificationTexts.profileChangeRequested(mine.getName()));
    return Optional.of(toResponse(saved, null));
  }

  /** The employee's open request, as the worker sees it; empty when none. */
  public Optional<ProfileChangeRequestResponse> open(Employee mine) {
    return repository.findFirstByShopIdAndEmployeeIdAndStatus(mine.getShopId(), mine.getId(),
        ProfileChangeStatus.PENDING).map(r -> toResponse(r, null));
  }

  /**
   * The worker takes the open request back (R10.1).
   *
   * @throws BaseException {@code HR_REQUEST_ALREADY_HANDLED} when nothing is waiting
   */
  public ProfileChangeRequestResponse withdraw(String userId, Employee mine) {
    ProfileChangeRequest done = withdrawOpen(mine.getShopId(), mine.getId(), userId);
    if (done == null) {
      throw alreadyHandled();
    }
    return toResponse(done, null);
  }

  // ---- manager -------------------------------------------------------------------------------

  /**
   * {@code GET /hr/profile-changes} (ADD_EDIT_EMPLOYEES): the shop's requests in one status
   * (default PENDING), newest first, at most {@value #MAX_LIST}, with each employee's code and
   * current name.
   */
  public List<ProfileChangeRequestResponse> list(String userId, String shopId, String status) {
    guard.require(userId, shopId, HrPermission.ADD_EDIT_EMPLOYEES);
    ProfileChangeStatus wanted = parseStatus(status);
    return queryRunner.read("profile_change_list", () -> {
      Query query = Query.query(Criteria.where("shopId").is(shopId).and("status").is(wanted))
          .with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(MAX_LIST);
      query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      List<ProfileChangeRequest> found = mongoTemplate.find(query, ProfileChangeRequest.class);
      Map<String, Employee> employees = employees(shopId,
          found.stream().map(ProfileChangeRequest::getEmployeeId).toList());
      return found.stream().map(r -> toResponse(r, employees.get(r.getEmployeeId()))).toList();
    });
  }

  /**
   * Approve (ADD_EDIT_EMPLOYEES, R10.3): in one transaction the request becomes APPROVED, the
   * account gets the name and phone, and the employee gets them with {@code profileRequestedAt}
   * cleared. After the commit: the employee's {@code EMPLOYEE_CHANGED} audit row and {@code
   * PROFILE_CHANGE_APPROVED} to the worker.
   *
   * @throws BaseException {@code HR_REQUEST_ALREADY_HANDLED} when the request is not PENDING
   */
  public ProfileChangeRequestResponse approve(String approverId, String shopId, String id,
      String note) {
    guard.require(approverId, shopId, HrPermission.ADD_EDIT_EMPLOYEES);
    String cleanNote = cleanNote(note);
    find(shopId, id);
    record Approved(ProfileChangeRequest request, EmployeeService.ProfileChange change) {}
    Approved approved = mongoTx.run(MongoTx.PROFILE_CHANGE_APPROVE, shopId, () -> {
      ProfileChangeRequest request = decide(shopId, id, ProfileChangeStatus.APPROVED,
          approverId, cleanNote);
      ProfileChangeRequest.Details wanted = request.getRequested();
      EmployeeService.ProfileChange change = employeeService.applyApprovedProfileChange(shopId,
          approverId, request.getEmployeeId(), request.getUserId(), wanted.getName(),
          wanted.getPhone())
          .orElseThrow(() -> new ValidationException(
              "This employee is no longer linked to the login that asked. Reject the request"));
      workerAccounts.updateProfile(request.getUserId(), wanted.getName(), wanted.getPhone());
      return new Approved(request, change);
    });
    ProfileChangeRequest request = approved.request();
    MongoTx.afterCommit(() -> {
      employeeService.auditProfileChange(shopId, approverId, approved.change(), request.getId());
      notificationService.notifyProfileChange(shopId, request.getUserId(),
          HrNotificationType.PROFILE_CHANGE_APPROVED, request.getId(),
          WorkerNotificationTexts.profileChangeApproved(shopName(shopId)));
    });
    return toResponse(request, approved.change().saved());
  }

  /**
   * Reject (ADD_EDIT_EMPLOYEES, R10.3): the old values stay; the worker is told, with the note.
   *
   * @throws BaseException {@code HR_REQUEST_ALREADY_HANDLED} when the request is not PENDING
   */
  public ProfileChangeRequestResponse reject(String approverId, String shopId, String id,
      String note) {
    guard.require(approverId, shopId, HrPermission.ADD_EDIT_EMPLOYEES);
    String cleanNote = cleanNote(note);
    find(shopId, id);
    ProfileChangeRequest rejected = decide(shopId, id, ProfileChangeStatus.REJECTED, approverId,
        cleanNote);
    notificationService.notifyProfileChange(shopId, rejected.getUserId(),
        HrNotificationType.PROFILE_CHANGE_REJECTED, rejected.getId(),
        WorkerNotificationTexts.profileChangeRejected(shopName(shopId), cleanNote));
    return toResponse(rejected, employees(shopId, List.of(rejected.getEmployeeId()))
        .get(rejected.getEmployeeId()));
  }

  // ---- steps ---------------------------------------------------------------------------------

  /** New values on the employee's open request; null when none is open. */
  private ProfileChangeRequest replaceOpen(String shopId, String employeeId,
      ProfileChangeRequest.Details requested, ProfileChangeRequest.Details before, Instant now) {
    return mongoTemplate.findAndModify(open(shopId, employeeId),
        new Update().set("requested", requested).set("before", before).set("updatedAt", now),
        FindAndModifyOptions.options().returnNew(true), ProfileChangeRequest.class);
  }

  /** The open request, now WITHDRAWN by the worker; null when none was open. */
  private ProfileChangeRequest withdrawOpen(String shopId, String employeeId, String userId) {
    Instant now = Instant.now();
    return mongoTemplate.findAndModify(open(shopId, employeeId),
        new Update().set("status", ProfileChangeStatus.WITHDRAWN).set("decidedAt", now)
            .set("decidedByUserId", userId).set("updatedAt", now),
        FindAndModifyOptions.options().returnNew(true), ProfileChangeRequest.class);
  }

  /** PENDING → {@code status}, claimed on the status: a second decision is a 409. */
  private ProfileChangeRequest decide(String shopId, String id, ProfileChangeStatus status,
      String approverId, String note) {
    Instant now = Instant.now();
    Update update = new Update().set("status", status).set("decidedAt", now)
        .set("decidedByUserId", approverId).set("updatedAt", now);
    if (note != null) {
      update.set("note", note);
    }
    ProfileChangeRequest done = mongoTemplate.findAndModify(
        Query.query(Criteria.where("_id").is(id).and("shopId").is(shopId).and("status")
            .is(ProfileChangeStatus.PENDING)),
        update, FindAndModifyOptions.options().returnNew(true), ProfileChangeRequest.class);
    if (done == null) {
      throw alreadyHandled();
    }
    return done;
  }

  private static Query open(String shopId, String employeeId) {
    return Query.query(Criteria.where("shopId").is(shopId).and("employeeId").is(employeeId)
        .and("status").is(ProfileChangeStatus.PENDING));
  }

  private ProfileChangeRequest find(String shopId, String id) {
    return repository.findByShopIdAndId(shopId, id)
        .orElseThrow(() -> new ResourceNotFoundException("Profile change request", "id", id));
  }

  private Map<String, Employee> employees(String shopId, List<String> ids) {
    Map<String, Employee> byId = new HashMap<>();
    if (ids.isEmpty()) {
      return byId;
    }
    Query query = Query.query(Criteria.where("shopId").is(shopId).and("_id")
        .in(new TreeSet<>(ids)));
    query.fields().include("code", "name");
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    for (Employee e : mongoTemplate.find(query, Employee.class)) {
      byId.put(e.getId(), e);
    }
    return byId;
  }

  private String shopName(String shopId) {
    String name = shopNamePort.getShopName(shopId);
    return StringUtils.hasText(name) ? name : "Your shop";
  }

  private static boolean sameAs(ProfileChangeRequest.Details a, ProfileChangeRequest.Details b) {
    return Objects.equals(a.getName(), b.getName()) && Objects.equals(a.getPhone(), b.getPhone());
  }

  private static String cleanNote(String note) {
    if (!StringUtils.hasText(note)) {
      return null;
    }
    String trimmed = note.trim();
    if (trimmed.length() > MAX_NOTE) {
      throw new ValidationException("The note may have at most " + MAX_NOTE + " characters");
    }
    return trimmed;
  }

  private static ProfileChangeStatus parseStatus(String status) {
    if (!StringUtils.hasText(status)) {
      return ProfileChangeStatus.PENDING;
    }
    try {
      return ProfileChangeStatus.valueOf(status.trim().toUpperCase());
    } catch (IllegalArgumentException e) {
      throw new ValidationException("Unknown status: " + status);
    }
  }

  private static BaseException alreadyHandled() {
    return new BaseException(ErrorCode.HR_REQUEST_ALREADY_HANDLED,
        ErrorCode.HR_REQUEST_ALREADY_HANDLED.getMessage());
  }

  static ProfileChangeRequestResponse toResponse(ProfileChangeRequest r, Employee employee) {
    ProfileChangeRequestResponse out = new ProfileChangeRequestResponse();
    out.setId(r.getId());
    out.setEmployeeId(r.getEmployeeId());
    if (employee != null) {
      out.setEmployeeCode(employee.getCode());
      out.setEmployeeName(employee.getName());
    }
    out.setRequested(values(r.getRequested()));
    out.setBefore(values(r.getBefore()));
    out.setStatus(r.getStatus());
    out.setCreatedAt(r.getCreatedAt());
    out.setUpdatedAt(r.getUpdatedAt());
    out.setDecidedAt(r.getDecidedAt());
    out.setDecidedByUserId(r.getDecidedByUserId());
    out.setNote(r.getNote());
    return out;
  }

  private static ProfileChangeRequestResponse.Values values(ProfileChangeRequest.Details d) {
    return d == null ? null : new ProfileChangeRequestResponse.Values(d.getName(), d.getPhone());
  }
}
