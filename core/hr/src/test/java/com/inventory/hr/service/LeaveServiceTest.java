package com.inventory.hr.service;

import static com.inventory.hr.HrTestFixtures.SHOP;
import static com.inventory.hr.HrTestFixtures.USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.DetailedException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.Holiday;
import com.inventory.hr.domain.model.LeaveRequest;
import com.inventory.hr.domain.model.LeaveType;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.LeaveOrigin;
import com.inventory.hr.domain.model.enums.LeaveRequestStatus;
import com.inventory.hr.domain.model.enums.LeaveYearStartMonth;
import com.inventory.hr.domain.repository.LeaveRequestRepository;
import com.inventory.hr.domain.repository.LeaveTypeRepository;
import com.inventory.hr.rest.dto.request.RecordLeaveRequest;
import com.inventory.hr.rest.dto.request.RequestLeaveRequest;
import com.inventory.hr.rest.dto.response.LeavePreviewResponse;
import com.inventory.hr.rest.dto.response.LeaveRequestResponse;
import com.inventory.hr.validation.LeaveRequestValidator;
import com.mongodb.client.result.DeleteResult;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeaveServiceTest {

  @Mock private MongoTemplate mongoTemplate;
  @Mock private LeaveRequestRepository leaveRequestRepository;
  @Mock private LeaveTypeRepository leaveTypeRepository;
  @Mock private HrPermissionGuard guard;
  @Mock private SelfServiceResolver selfServiceResolver;
  @Mock private HrSettingsService settingsService;
  @Mock private LeaveBalanceService balanceService;
  @Mock private PeriodLockService periodLockService;
  @Mock private HrAuditService auditService;
  @Mock private HrNotificationService notificationService;
  @Mock private MongoTx mongoTx;
  @Mock private PunchDayService punchDayService;
  @Spy private LeaveRequestValidator validator = new LeaveRequestValidator();
  @Spy private HrQueryRunner queryRunner = new HrQueryRunner();
  @InjectMocks private LeaveService service;

  private final LeaveType casual = type("casual", true, "12");
  private final LeaveType unpaid = type("unpaid", false, null);

  private static LeaveType type(String id, boolean paid, String quota) {
    LeaveType t = new LeaveType();
    t.setId(id);
    t.setName(id.equals("casual") ? "Casual" : "Unpaid leave");
    t.setPaid(paid);
    t.setYearlyQuotaDays(quota != null ? new BigDecimal(quota) : null);
    t.setActive(true);
    return t;
  }

  private static Employee employee() {
    Employee e = new Employee();
    e.setId("e1");
    e.setCode("EMP-001");
    e.setName("Ravi");
    e.setJoinDate("2024-01-01");
    e.setUserId("login-e1");
    return e;
  }

  @BeforeEach
  void setUp() {
    // the transaction itself is MongoTx's (MongoTxIT); here it just runs the work
    when(mongoTx.run(anyString(), anyString(), any(Supplier.class)))
        .thenAnswer(i -> ((Supplier<?>) i.getArgument(2)).get());
    when(settingsService.effectiveSettings(SHOP))
        .thenReturn(HrSettingsService.withDefaults(null, SHOP));
    when(leaveTypeRepository.findByShopIdAndId(SHOP, "casual")).thenReturn(Optional.of(casual));
    when(leaveTypeRepository.findByShopIdAndId(SHOP, "unpaid")).thenReturn(Optional.of(unpaid));
    when(mongoTemplate.findOne(any(Query.class), eq(Employee.class))).thenReturn(employee());
    when(mongoTemplate.find(any(Query.class), eq(Holiday.class))).thenReturn(List.of());
    when(mongoTemplate.find(any(Query.class), eq(Employee.class))).thenReturn(List.of(employee()));
    when(mongoTemplate.exists(any(Query.class), eq(LeaveRequest.class))).thenReturn(false);
    when(mongoTemplate.remove(any(Query.class), eq(AttendanceDay.class)))
        .thenReturn(DeleteResult.acknowledged(1));
    when(leaveRequestRepository.insert(any(LeaveRequest.class))).thenAnswer(i -> {
      LeaveRequest r = i.getArgument(0);
      r.setId("new");
      return r;
    });
    when(balanceService.balanceFor(eq(SHOP), any(Employee.class), any(LeaveType.class),
        anyString(), any(LeaveYearStartMonth.class)))
        .thenReturn(new LeaveBalanceService.Balance(new BigDecimal("12"), BigDecimal.ZERO,
            new BigDecimal("12")));
  }

  /** Fri 4 to Mon 7 April 2025: Sunday 6 is a week-off, so 3 working days. */
  private static RecordLeaveRequest record(String type) {
    return new RecordLeaveRequest("e1", type, "2025-04-04", "2025-04-07", null, "family");
  }

  @Test
  void recordedLeaveIsApprovedCountsWorkingDaysAndCleansUpOnlyThoseMarks() {
    LeaveRequestResponse r = service.record(USER, SHOP, record("casual"));

    assertEquals(LeaveRequestStatus.APPROVED, r.getStatus());
    assertEquals(LeaveOrigin.RECORDED, r.getOrigin());
    assertEquals(0, r.getDays().compareTo(new BigDecimal("3")));
    assertEquals("2025", r.getLeaveYear());
    verify(guard).require(USER, SHOP, HrPermission.MARK_ATTENDANCE);
    verify(periodLockService).assertOpenFor(any(), eq(SHOP), anyCollection(), anyInt());
    ArgumentCaptor<Query> removed = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).remove(removed.capture(), eq(AttendanceDay.class));
    Document date = (Document) removed.getValue().getQueryObject().get("date");
    assertEquals(List.of("2025-04-04", "2025-04-05", "2025-04-07"), date.get("$in"));
    verify(notificationService).notifyUser(eq(SHOP), eq("login-e1"),
        eq(HrNotificationType.LEAVE_APPROVED), eq("new"), anyString());
  }

  @Test
  void aPaidTypeOverItsBalanceTellsTheUserToChooseUnpaid() {
    when(balanceService.balanceFor(eq(SHOP), any(Employee.class), eq(casual), anyString(),
        any(LeaveYearStartMonth.class))).thenReturn(new LeaveBalanceService.Balance(
            new BigDecimal("12"), new BigDecimal("10"), new BigDecimal("2")));

    BaseException e = assertThrows(BaseException.class,
        () -> service.record(USER, SHOP, record("casual")));

    assertEquals(ErrorCode.HR_LEAVE_BALANCE_EXCEEDED, e.getErrorCode());
    assertTrue(e.getMessage().contains("unpaid"));
    verify(leaveRequestRepository, never()).insert(any(LeaveRequest.class));
  }

  @Test
  void unpaidLeaveHasNoBalanceCheck() {
    service.record(USER, SHOP, record("unpaid"));
    verify(balanceService, never()).balanceFor(anyString(), any(), any(), anyString(), any());
  }

  @Test
  void anOverlapIs409() {
    when(mongoTemplate.exists(any(Query.class), eq(LeaveRequest.class))).thenReturn(true);

    BaseException e = assertThrows(BaseException.class,
        () -> service.record(USER, SHOP, record("unpaid")));
    assertEquals(ErrorCode.HR_LEAVE_OVERLAP, e.getErrorCode());
  }

  @Test
  void aLockedMonthRejectsRecordedLeave() {
    doThrow(new BaseException(ErrorCode.HR_PERIOD_LOCKED, "locked"))
        .when(periodLockService).assertOpenFor(any(), eq(SHOP), anyCollection(), anyInt());

    assertThrows(BaseException.class, () -> service.record(USER, SHOP, record("unpaid")));
    verify(leaveRequestRepository, never()).insert(any(LeaveRequest.class));
  }

  @Test
  void aRequestMayNotCrossTheLeaveYearOrCoverOnlyOffDays() {
    assertThrows(ValidationException.class, () -> service.record(USER, SHOP,
        new RecordLeaveRequest("e1", "unpaid", "2025-12-30", "2026-01-02", null, null)));
    // Sunday only
    assertThrows(ValidationException.class, () -> service.record(USER, SHOP,
        new RecordLeaveRequest("e1", "unpaid", "2025-04-06", "2025-04-06", null, null)));
  }

  @Test
  void aSelfRequestIsPendingAndNotifiesApprovers() {
    when(selfServiceResolver.resolve(SHOP, "login-e1")).thenReturn(employee());

    LeaveRequestResponse r = service.requestForSelf(SHOP, "login-e1",
        new RequestLeaveRequest("casual", "2025-04-08", "2025-04-08", true, null));

    assertEquals(LeaveRequestStatus.PENDING, r.getStatus());
    assertEquals(0, r.getDays().compareTo(new BigDecimal("0.5")));
    verify(notificationService).notifyApprovers(eq(SHOP), eq(HrNotificationType.LEAVE_REQUESTED),
        anyString(), eq("new"));
    verify(mongoTemplate, never()).remove(any(Query.class), eq(AttendanceDay.class));
  }

  private static LeaveRequest stored(LeaveRequestStatus status) {
    LeaveRequest r = new LeaveRequest();
    r.setId("l1");
    r.setShopId(SHOP);
    r.setEmployeeId("e1");
    r.setLeaveTypeId("casual");
    r.setFromDate("2025-04-07");
    r.setToDate("2025-04-08");
    r.setStatus(status);
    r.setRequestedByUserId("login-e1");
    return r;
  }

  @Test
  void approveChecksTheLockThenClaimsThenCleansUp() {
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.PENDING)));
    LeaveRequest approved = stored(LeaveRequestStatus.APPROVED);
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class))).thenReturn(approved);

    service.approve(USER, SHOP, "l1", "ok");

    InOrder order = inOrder(periodLockService, mongoTemplate);
    order.verify(periodLockService).assertOpenFor(any(), eq(SHOP), anyCollection(), anyInt());
    order.verify(mongoTemplate).findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class));
    order.verify(mongoTemplate).remove(any(Query.class), eq(AttendanceDay.class));
    verify(guard).require(USER, SHOP, HrPermission.APPROVE_LEAVE);
    verify(notificationService).notifyUser(eq(SHOP), eq("login-e1"),
        eq(HrNotificationType.LEAVE_APPROVED), eq("l1"), anyString());
  }

  @Test
  void approvingADecidedRequestOrLosingTheRaceIs409() {
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.REJECTED)));
    BaseException e = assertThrows(BaseException.class,
        () -> service.approve(USER, SHOP, "l1", null));
    assertEquals(ErrorCode.HR_LEAVE_STATE_CONFLICT, e.getErrorCode());

    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.PENDING)));
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class))).thenReturn(null);
    e = assertThrows(BaseException.class, () -> service.approve(USER, SHOP, "l1", null));
    assertEquals(ErrorCode.HR_LEAVE_STATE_CONFLICT, e.getErrorCode());
    verify(mongoTemplate, never()).remove(any(Query.class), eq(AttendanceDay.class));
  }

  @Test
  void cancellingApprovedLeaveChecksTheLockButPendingDoesNot() {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class)))
        .thenReturn(stored(LeaveRequestStatus.CANCELLED));
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.PENDING)));

    service.cancel(USER, SHOP, "l1", null);
    verify(periodLockService, never()).assertOpenFor(any(), anyString(), anyCollection(), anyInt());
    verify(guard).requireOneOf(USER, SHOP, HrPermission.APPROVE_LEAVE,
        HrPermission.MARK_ATTENDANCE);

    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.APPROVED)));
    service.cancel(USER, SHOP, "l1", null);
    verify(periodLockService).assertOpenFor(any(), eq(SHOP), anyCollection(), anyInt());
  }

  @Test
  void cancelOwnOfAnotherEmployeesRequestIs404() {
    Employee other = employee();
    other.setId("e2");
    when(selfServiceResolver.resolve(SHOP, "login-e2")).thenReturn(other);
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.PENDING)));

    assertThrows(ResourceNotFoundException.class,
        () -> service.cancelOwn(SHOP, "login-e2", "l1", null));
    verify(mongoTemplate, never()).findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class));
  }

  @Test
  void aRaceFoundAfterTheInsertTakesTheInsertBack() {
    // the pre-check sees nothing, the recheck after the insert sees a concurrent request
    when(mongoTemplate.exists(any(Query.class), eq(LeaveRequest.class))).thenReturn(false, true);

    BaseException e = assertThrows(BaseException.class,
        () -> service.record(USER, SHOP, record("unpaid")));

    assertEquals(ErrorCode.HR_LEAVE_OVERLAP, e.getErrorCode());
    verify(mongoTemplate).remove(any(Query.class), eq(LeaveRequest.class));
    verify(mongoTemplate, never()).remove(any(Query.class), eq(AttendanceDay.class));
  }

  @Test
  void anApprovalThatPushesThePaidBalanceBelowZeroGoesBackToPending() {
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.PENDING)));
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class)))
        .thenReturn(stored(LeaveRequestStatus.APPROVED));
    when(balanceService.balanceFor(eq(SHOP), any(Employee.class), eq(casual), anyString(),
        any(LeaveYearStartMonth.class))).thenReturn(
            new LeaveBalanceService.Balance(new BigDecimal("12"), new BigDecimal("10"),
                new BigDecimal("2")),
            new LeaveBalanceService.Balance(new BigDecimal("12"), new BigDecimal("13"),
                new BigDecimal("-1")));

    BaseException e = assertThrows(BaseException.class,
        () -> service.approve(USER, SHOP, "l1", null));

    assertEquals(ErrorCode.HR_LEAVE_BALANCE_EXCEEDED, e.getErrorCode());
    verify(mongoTemplate).updateFirst(any(Query.class), any(Update.class),
        eq(LeaveRequest.class));
    verify(mongoTemplate, never()).remove(any(Query.class), eq(AttendanceDay.class));
  }

  @Test
  void anotherShopsEmployeeIs404() {
    when(mongoTemplate.findOne(any(Query.class), eq(Employee.class))).thenReturn(null);

    assertThrows(ResourceNotFoundException.class,
        () -> service.record(USER, SHOP, record("unpaid")));
  }

  // ---- cancellation requests (team-app-fixes R8) ----------------------------------------------

  private LeaveRequest answerFindAndModify(LeaveRequestStatus status) {
    LeaveRequest r = stored(status);
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class))).thenReturn(r);
    return r;
  }

  private Update capturedUpdate() {
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).findAndModify(any(Query.class), update.capture(),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class));
    return update.getValue();
  }

  @Test
  void cancellingOwnApprovedLeaveAsksTheApproversAndKeepsTheLeave() {
    when(selfServiceResolver.resolve(SHOP, "login-e1")).thenReturn(employee());
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.APPROVED)));
    answerFindAndModify(LeaveRequestStatus.CANCEL_REQUESTED);

    LeaveRequestResponse out = service.cancelOwn(SHOP, "login-e1", "l1", "  plans changed ");

    assertEquals(LeaveRequestStatus.CANCEL_REQUESTED, out.getStatus());
    Document set = (Document) capturedUpdate().getUpdateObject().get("$set");
    assertEquals(LeaveRequestStatus.CANCEL_REQUESTED, set.get("status"));
    assertEquals("plans changed", set.get("cancelReason"));
    assertTrue(!set.containsKey("decidedAt"), "nothing is decided yet");
    verify(periodLockService).assertOpenFor(eq("login-e1"), eq(SHOP), anyCollection(), anyInt());
    verify(notificationService).notifyApprovers(eq(SHOP),
        eq(HrNotificationType.LEAVE_CANCEL_REQUESTED), anyString(), eq("l1"));
    verify(mongoTx, never()).run(anyString(), anyString(), any(Supplier.class));
    verify(punchDayService, never()).rederiveDays(any(), any(), any(), any());
  }

  @Test
  void cancellingOwnPendingLeaveStillCancelsAtOnce() {
    when(selfServiceResolver.resolve(SHOP, "login-e1")).thenReturn(employee());
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.PENDING)));
    answerFindAndModify(LeaveRequestStatus.CANCELLED);

    LeaveRequestResponse out = service.cancelOwn(SHOP, "login-e1", "l1", null);

    assertEquals(LeaveRequestStatus.CANCELLED, out.getStatus());
    verify(notificationService, never()).notifyApprovers(any(), any(), any(), any());
    verify(periodLockService, never()).assertOpenFor(any(), anyString(), anyCollection(), anyInt());
  }

  @Test
  void askingTwiceToCancelIs409() {
    when(selfServiceResolver.resolve(SHOP, "login-e1")).thenReturn(employee());
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.CANCEL_REQUESTED)));

    BaseException e = assertThrows(BaseException.class,
        () -> service.cancelOwn(SHOP, "login-e1", "l1", null));

    assertEquals(ErrorCode.HR_LEAVE_STATE_CONFLICT, e.getErrorCode());
  }

  @Test
  void approvingACancellationReDerivesEveryDateInOneTransactionThenTellsTheWorker() {
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.CANCEL_REQUESTED)));
    answerFindAndModify(LeaveRequestStatus.CANCELLED);

    LeaveRequestResponse out = service.approveCancel(USER, SHOP, "l1", "ok");

    assertEquals(LeaveRequestStatus.CANCELLED, out.getStatus());
    verify(guard).require(USER, SHOP, HrPermission.APPROVE_LEAVE);
    InOrder order = inOrder(periodLockService, mongoTx, mongoTemplate, punchDayService,
        notificationService);
    order.verify(periodLockService).assertOpenFor(eq(USER), eq(SHOP), anyCollection(), anyInt());
    order.verify(mongoTx).run(eq(MongoTx.LEAVE_CANCEL_APPROVE), eq(SHOP), any(Supplier.class));
    order.verify(mongoTemplate).findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class));
    order.verify(punchDayService).rederiveDays(eq(SHOP), any(Employee.class),
        eq(List.of("2025-04-07", "2025-04-08")), any());
    order.verify(notificationService).notifyUser(SHOP, "login-e1",
        HrNotificationType.LEAVE_CANCEL_APPROVED, "l1",
        "Your leave was cancelled: 2025-04-07 to 2025-04-08");
    Document set = (Document) capturedUpdate().getUpdateObject().get("$set");
    assertEquals("ok", set.get("cancelDecisionNote"));
    assertTrue(set.containsKey("decidedAt"), "a finalise recheck sees the change");
  }

  /** A leave over a weekly off: every date is re-derived, not only today's working dates. */
  @Test
  void approvingACancellationReDerivesTheWeeklyOffInsideTheLeaveToo() {
    LeaveRequest asked = stored(LeaveRequestStatus.CANCEL_REQUESTED);
    asked.setFromDate("2025-04-05"); // Saturday; Sunday 6 is the default weekly off
    asked.setToDate("2025-04-07");
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1")).thenReturn(Optional.of(asked));
    answerFindAndModify(LeaveRequestStatus.CANCELLED);

    service.approveCancel(USER, SHOP, "l1", null);

    verify(punchDayService).rederiveDays(eq(SHOP), any(Employee.class),
        eq(List.of("2025-04-05", "2025-04-06", "2025-04-07")), any());
  }

  @Test
  void approvingACancellationThatIsNotAskedIs409() {
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.APPROVED)));

    BaseException e = assertThrows(BaseException.class,
        () -> service.approveCancel(USER, SHOP, "l1", null));

    assertEquals(ErrorCode.HR_LEAVE_STATE_CONFLICT, e.getErrorCode());
    verify(mongoTx, never()).run(anyString(), anyString(), any(Supplier.class));
  }

  @Test
  void approvingACancellationInAFinalisedMonthIsRefusedAndChangesNothing() {
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.CANCEL_REQUESTED)));
    doThrow(new BaseException(ErrorCode.HR_PERIOD_LOCKED, "locked"))
        .when(periodLockService).assertOpenFor(any(), anyString(), anyCollection(), anyInt());

    BaseException e = assertThrows(BaseException.class,
        () -> service.approveCancel(USER, SHOP, "l1", null));

    assertEquals(ErrorCode.HR_PERIOD_LOCKED, e.getErrorCode());
    verify(mongoTx, never()).run(anyString(), anyString(), any(Supplier.class));
    verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any());
  }

  @Test
  void keepingTheLeaveGoesBackToApprovedAndTellsTheWorker() {
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.CANCEL_REQUESTED)));
    answerFindAndModify(LeaveRequestStatus.APPROVED);

    LeaveRequestResponse out = service.keepLeave(USER, SHOP, "l1", "busy week");

    assertEquals(LeaveRequestStatus.APPROVED, out.getStatus());
    verify(guard).require(USER, SHOP, HrPermission.APPROVE_LEAVE);
    Document update = capturedUpdate().getUpdateObject();
    assertEquals(LeaveRequestStatus.APPROVED, ((Document) update.get("$set")).get("status"));
    assertEquals("busy week", ((Document) update.get("$set")).get("cancelDecisionNote"));
    assertTrue(((Document) update.get("$unset")).containsKey("cancelRequestedAt"));
    verify(notificationService).notifyUser(eq(SHOP), eq("login-e1"),
        eq(HrNotificationType.LEAVE_CANCEL_KEPT), eq("l1"), anyString());
    verify(punchDayService, never()).rederiveDays(any(), any(), any(), any());
  }

  @Test
  void theWorkerCanWithdrawTheirCancellationRequest() {
    when(selfServiceResolver.resolve(SHOP, "login-e1")).thenReturn(employee());
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.CANCEL_REQUESTED)));
    answerFindAndModify(LeaveRequestStatus.APPROVED);

    LeaveRequestResponse out = service.withdrawCancelOwn(SHOP, "login-e1", "l1");

    assertEquals(LeaveRequestStatus.APPROVED, out.getStatus());
    verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any());
    verify(notificationService).removeLeaveCancelRequested(SHOP, "l1");
  }

  @Test
  void withdrawingWhenNothingWasAskedIs409() {
    when(selfServiceResolver.resolve(SHOP, "login-e1")).thenReturn(employee());
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.APPROVED)));
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(LeaveRequest.class))).thenReturn(null);

    BaseException e = assertThrows(BaseException.class,
        () -> service.withdrawCancelOwn(SHOP, "login-e1", "l1"));

    assertEquals(ErrorCode.HR_LEAVE_STATE_CONFLICT, e.getErrorCode());
    verify(notificationService, never()).removeLeaveCancelRequested(any(), any());
  }

  @Test
  void aStaffCancelOfApprovedLeaveAlsoReDerivesTheDays() {
    when(leaveRequestRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(stored(LeaveRequestStatus.APPROVED)));
    answerFindAndModify(LeaveRequestStatus.CANCELLED);

    service.cancel(USER, SHOP, "l1", null);

    verify(punchDayService).rederiveDays(eq(SHOP), any(Employee.class),
        eq(List.of("2025-04-07", "2025-04-08")), any());
    // the worker did not ask, so there is no "your cancellation" message
    verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any());
  }

  // ---- max days in a row (team-app-fixes R9) --------------------------------------------------

  private void anotherCasualRequest(String from, String to) {
    LeaveRequest other = new LeaveRequest();
    other.setId("other");
    other.setFromDate(from);
    other.setToDate(to);
    when(mongoTemplate.find(any(Query.class), eq(LeaveRequest.class))).thenReturn(List.of(other));
  }

  @Test
  void leaveThatMakesTooManyDaysInARowIsRefusedWithTheTypesMessage() {
    casual.setMaxConsecutiveDays(3);
    // Fri 4 – Mon 7 is 3 working days; Tue 8 already asked for makes 4 in a row
    anotherCasualRequest("2025-04-08", "2025-04-08");

    BaseException e = assertThrows(BaseException.class,
        () -> service.record(USER, SHOP, record("casual")));

    assertEquals(ErrorCode.HR_LEAVE_MAX_CONSECUTIVE, e.getErrorCode());
    assertEquals("Casual leave: at most 3 days in a row", e.getMessage());
    DetailedException detailed = (DetailedException) e;
    assertEquals(3, detailed.getDetails().get("maxConsecutiveDays"));
    assertEquals(0, new BigDecimal("4").compareTo(
        (BigDecimal) detailed.getDetails().get("consecutiveDays")));
    verify(leaveRequestRepository, never()).insert(any(LeaveRequest.class));
  }

  @Test
  void leaveWithinTheLimitInARowIsRecorded() {
    casual.setMaxConsecutiveDays(3);
    // Wed 9 is apart from Fri 4 – Mon 7 by the working Tuesday 8
    anotherCasualRequest("2025-04-09", "2025-04-09");

    LeaveRequestResponse out = service.record(USER, SHOP, record("casual"));

    assertEquals(LeaveRequestStatus.APPROVED, out.getStatus());
  }

  @Test
  void aTypeWithoutALimitReadsNoOtherRequests() {
    service.record(USER, SHOP, record("casual"));

    verify(mongoTemplate, never()).find(any(Query.class), eq(LeaveRequest.class));
  }

  @Test
  void thePreviewSaysWhyItWouldBeRefused() {
    casual.setMaxConsecutiveDays(3);
    anotherCasualRequest("2025-04-08", "2025-04-08");

    LeavePreviewResponse preview = service.preview(USER, SHOP, "e1", "casual", "2025-04-04",
        "2025-04-07", null);

    assertTrue(preview.isBlocked());
    assertEquals("HR_LEAVE_MAX_CONSECUTIVE", preview.getBlockedCode());
    assertEquals("Casual leave: at most 3 days in a row", preview.getBlockedMessage());
    assertEquals(3, preview.getMaxConsecutiveDays());
    assertEquals(0, new BigDecimal("4").compareTo(preview.getConsecutiveDays()));
    assertEquals(0, new BigDecimal("3").compareTo(preview.getDays()));
  }

  /** Two touching requests sent at once: the second look after the insert takes ours back. */
  @Test
  void aTouchingRequestFoundAfterTheInsertTakesTheInsertBack() {
    casual.setMaxConsecutiveDays(3);
    LeaveRequest other = new LeaveRequest();
    other.setId("other");
    other.setFromDate("2025-04-08");
    other.setToDate("2025-04-08");
    // the pre-check sees nothing, the recheck after the insert sees the concurrent request
    when(mongoTemplate.find(any(Query.class), eq(LeaveRequest.class)))
        .thenReturn(List.of(), List.of(other));

    BaseException e = assertThrows(BaseException.class,
        () -> service.record(USER, SHOP, record("casual")));

    assertEquals(ErrorCode.HR_LEAVE_MAX_CONSECUTIVE, e.getErrorCode());
    verify(mongoTemplate).remove(any(Query.class), eq(LeaveRequest.class));
    verify(mongoTemplate, never()).remove(any(Query.class), eq(AttendanceDay.class));
  }
}
