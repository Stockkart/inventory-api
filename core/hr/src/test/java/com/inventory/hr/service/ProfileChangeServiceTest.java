package com.inventory.hr.service;

import static com.inventory.hr.HrTestFixtures.SHOP;
import static com.inventory.hr.HrTestFixtures.USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.hr.api.port.ShopNamePort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.ProfileChangeRequest;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import com.inventory.hr.domain.repository.ProfileChangeRequestRepository;
import com.inventory.hr.rest.dto.response.ProfileChangeRequestResponse;
import com.inventory.hr.validation.EmployeeValidator;
import com.inventory.hr.validation.ProfileChangeValidator;
import com.inventory.user.api.WorkerAccounts;
import com.inventory.user.api.WorkerAccounts.AccountView;
import java.time.Instant;
import java.util.Map;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** Team-app-fixes R10: name and phone changes from the Team app wait for approval. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileChangeServiceTest {

  private static final String WORKER = "login-w";

  @Mock private ProfileChangeRequestRepository repository;
  @Mock private MongoTemplate mongoTemplate;
  @Mock private MongoTx mongoTx;
  @Mock private HrPermissionGuard guard;
  @Mock private WorkerAccounts workerAccounts;
  @Mock private EmployeeService employeeService;
  @Spy private EmployeeValidator validator = new EmployeeValidator();
  @Spy private ProfileChangeValidator profileChangeValidator = new ProfileChangeValidator();
  @Mock private HrNotificationService notificationService;
  @Mock private ShopNamePort shopNamePort;
  @Spy private HrQueryRunner queryRunner = new HrQueryRunner();
  @InjectMocks private ProfileChangeService service;

  private Employee mine;

  @BeforeEach
  void setUp() {
    mine = new Employee();
    mine.setId("e1");
    mine.setShopId(SHOP);
    mine.setCode("EMP-001");
    mine.setName("Priya Sharma");
    mine.setPhone("9876543210");
    mine.setUserId(WORKER);
    mine.setStatus(EmployeeStatus.ACTIVE);
    when(workerAccounts.account(WORKER)).thenReturn(Optional.of(new AccountView(WORKER,
        "Priya Sharma", "p@example.com", "9876543210", "WORKER", SHOP, true)));
    when(shopNamePort.getShopName(SHOP)).thenReturn("Sri Ganesh Stores");
    when(mongoTx.run(anyString(), anyString(), any(Supplier.class)))
        .thenAnswer(i -> ((Supplier<?>) i.getArgument(2)).get());
    when(repository.insert(any(ProfileChangeRequest.class))).thenAnswer(i -> {
      ProfileChangeRequest r = i.getArgument(0);
      r.setId("pc-1");
      return r;
    });
    when(repository.findById("pc-1")).thenReturn(Optional.of(pending()));
  }

  private static ProfileChangeRequest pending() {
    return new ProfileChangeRequest("pc-1", SHOP, "e1", WORKER,
        new ProfileChangeRequest.Details("Priya S", "9876543211"),
        new ProfileChangeRequest.Details("Priya Sharma", "9876543210"),
        ProfileChangeStatus.PENDING, Instant.EPOCH, Instant.EPOCH, null, null, null);
  }

  private void findAndModifyAnswers(ProfileChangeRequest answer) {
    when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(ProfileChangeRequest.class))).thenReturn(answer);
  }

  // ---- worker ----------------------------------------------------------------------------------

  @Test
  void anEditOpensARequestWithTheNormalisedValuesAndAsksTheApprovers() {
    findAndModifyAnswers(null);

    ProfileChangeRequestResponse out = service.submit(WORKER, mine, "  Priya S ",
        "+91 98765 43211").orElseThrow();

    ArgumentCaptor<ProfileChangeRequest> inserted =
        ArgumentCaptor.forClass(ProfileChangeRequest.class);
    verify(repository).insert(inserted.capture());
    ProfileChangeRequest r = inserted.getValue();
    assertEquals(ProfileChangeStatus.PENDING, r.getStatus());
    assertEquals("Priya S", r.getRequested().getName());
    assertEquals("9876543211", r.getRequested().getPhone());
    assertEquals("Priya Sharma", r.getBefore().getName());
    assertEquals("e1", r.getEmployeeId());
    assertEquals(WORKER, r.getUserId());
    assertEquals("Priya S", out.getRequested().getName());
    verify(notificationService).notifyProfileChange(SHOP, null,
        HrNotificationType.PROFILE_CHANGE_REQUESTED, "pc-1",
        "Priya Sharma asked to change their name or phone");
    // nothing applied
    verify(workerAccounts, never()).updateProfile(any(), any(), any());
    verifyNoInteractions(employeeService);
  }

  /**
   * A later edit withdraws the open request and opens a new one with a new id, so an approver
   * acting on the old values cannot approve the new ones; the old bell row goes.
   */
  @Test
  void aSecondEditWithdrawsTheOpenRequestAndOpensANewOne() {
    ProfileChangeRequest withdrawn = pending();
    withdrawn.setId("pc-old");
    withdrawn.setStatus(ProfileChangeStatus.WITHDRAWN);
    findAndModifyAnswers(withdrawn);

    ProfileChangeRequestResponse out = service.submit(WORKER, mine, "Priya K", "9876543212")
        .orElseThrow();

    assertEquals("pc-1", out.getId());
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).findAndModify(any(Query.class), update.capture(),
        any(FindAndModifyOptions.class), eq(ProfileChangeRequest.class));
    assertEquals(ProfileChangeStatus.WITHDRAWN,
        ((Document) update.getValue().getUpdateObject().get("$set")).get("status"));
    InOrder order = inOrder(notificationService, repository);
    order.verify(notificationService).removeProfileChangeRequested(SHOP, "pc-old");
    order.verify(repository).insert(any(ProfileChangeRequest.class));
    order.verify(notificationService).notifyProfileChange(eq(SHOP), eq(null),
        eq(HrNotificationType.PROFILE_CHANGE_REQUESTED), eq("pc-1"), anyString());
  }

  @Test
  void aBellRowForARequestARacingEditAlreadyWithdrewIsTakenBack() {
    findAndModifyAnswers(null);
    ProfileChangeRequest withdrawn = pending();
    withdrawn.setStatus(ProfileChangeStatus.WITHDRAWN);
    when(repository.findById("pc-1")).thenReturn(Optional.of(withdrawn));

    service.submit(WORKER, mine, "Priya S", "9876543211");

    InOrder order = inOrder(notificationService);
    order.verify(notificationService).notifyProfileChange(eq(SHOP), eq(null),
        eq(HrNotificationType.PROFILE_CHANGE_REQUESTED), eq("pc-1"), anyString());
    order.verify(notificationService).removeProfileChangeRequested(SHOP, "pc-1");
  }

  @Test
  void aRacingEditOfTheSameWorkerIsAConcurrentUpdate() {
    findAndModifyAnswers(null);
    when(repository.insert(any(ProfileChangeRequest.class)))
        .thenThrow(new DuplicateKeyException("shop_employee_open_unique"));

    BaseException e = assertThrows(BaseException.class,
        () -> service.submit(WORKER, mine, "Priya S", "9876543211"));

    assertEquals(ErrorCode.HR_CONCURRENT_UPDATE, e.getErrorCode());
    verify(notificationService, never()).notifyProfileChange(any(), any(), any(), any(), any());
  }

  @Test
  void sendingTheStoredValuesAgainAsksNothingAndWithdrawsTheOpenRequest() {
    findAndModifyAnswers(pending());

    assertTrue(service.submit(WORKER, mine, "Priya Sharma", "98765 43210").isEmpty());

    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).findAndModify(any(Query.class), update.capture(),
        any(FindAndModifyOptions.class), eq(ProfileChangeRequest.class));
    assertEquals(ProfileChangeStatus.WITHDRAWN,
        ((Document) update.getValue().getUpdateObject().get("$set")).get("status"));
    verify(notificationService).removeProfileChangeRequested(SHOP, "pc-1");
    verify(notificationService, never()).notifyProfileChange(any(), any(), any(), any(), any());
    verify(repository, never()).insert(any(ProfileChangeRequest.class));
  }

  @Test
  void aBadPhoneIsRefusedAndNothingIsWritten() {
    assertThrows(ValidationException.class,
        () -> service.submit(WORKER, mine, "Priya S", "12345"));

    verifyNoInteractions(mongoTemplate, notificationService);
    verify(repository, never()).insert(any(ProfileChangeRequest.class));
  }

  @Test
  void withdrawingWhenNothingWaitsIs409() {
    findAndModifyAnswers(null);

    BaseException e = assertThrows(BaseException.class, () -> service.withdraw(WORKER, mine));

    assertEquals(ErrorCode.HR_REQUEST_ALREADY_HANDLED, e.getErrorCode());
  }

  // ---- manager ---------------------------------------------------------------------------------

  @Test
  void approvingAppliesTheEmployeeAndTheAccountInOneTransactionThenAuditsAndTellsTheWorker() {
    when(repository.findByShopIdAndId(SHOP, "pc-1")).thenReturn(Optional.of(pending()));
    ProfileChangeRequest approved = pending();
    approved.setStatus(ProfileChangeStatus.APPROVED);
    findAndModifyAnswers(approved);
    EmployeeService.ProfileChange change = new EmployeeService.ProfileChange(mine,
        Map.of("name", "Priya Sharma"), Map.of("name", "Priya S"));
    when(employeeService.applyApprovedProfileChange(SHOP, USER, "e1", WORKER, "Priya S",
        "9876543211")).thenReturn(Optional.of(change));

    ProfileChangeRequestResponse out = service.approve(USER, SHOP, "pc-1", " ok ");

    assertEquals(ProfileChangeStatus.APPROVED, out.getStatus());
    verify(guard).require(USER, SHOP, HrPermission.ADD_EDIT_EMPLOYEES);
    InOrder order = inOrder(mongoTx, mongoTemplate, employeeService, workerAccounts,
        notificationService);
    order.verify(mongoTx).run(eq(MongoTx.PROFILE_CHANGE_APPROVE), eq(SHOP), any(Supplier.class));
    order.verify(mongoTemplate).findAndModify(any(Query.class), any(Update.class),
        any(FindAndModifyOptions.class), eq(ProfileChangeRequest.class));
    order.verify(employeeService).applyApprovedProfileChange(SHOP, USER, "e1", WORKER,
        "Priya S", "9876543211");
    order.verify(workerAccounts).updateProfile(WORKER, "Priya S", "9876543211");
    order.verify(employeeService).auditProfileChange(SHOP, USER, change, "pc-1");
    order.verify(notificationService).notifyProfileChange(SHOP, WORKER,
        HrNotificationType.PROFILE_CHANGE_APPROVED, "pc-1",
        "Sri Ganesh Stores approved your profile change");
  }

  @Test
  void approvingADecidedRequestIs409AndAppliesNothing() {
    when(repository.findByShopIdAndId(SHOP, "pc-1")).thenReturn(Optional.of(pending()));
    findAndModifyAnswers(null);

    BaseException e = assertThrows(BaseException.class,
        () -> service.approve(USER, SHOP, "pc-1", null));

    assertEquals(ErrorCode.HR_REQUEST_ALREADY_HANDLED, e.getErrorCode());
    verifyNoInteractions(employeeService);
    verify(workerAccounts, never()).updateProfile(any(), any(), any());
  }

  @Test
  void approvingForAnEmployeeNoLongerLinkedIsRefusedBeforeTheAccount() {
    when(repository.findByShopIdAndId(SHOP, "pc-1")).thenReturn(Optional.of(pending()));
    findAndModifyAnswers(pending());
    when(employeeService.applyApprovedProfileChange(any(), any(), any(), any(), any(), any()))
        .thenReturn(Optional.empty());

    assertThrows(ValidationException.class, () -> service.approve(USER, SHOP, "pc-1", null));

    verify(workerAccounts, never()).updateProfile(any(), any(), any());
    verify(notificationService, never()).notifyProfileChange(any(), any(), any(), any(), any());
  }

  @Test
  void rejectingKeepsTheOldValuesAndTellsTheWorkerWhy() {
    when(repository.findByShopIdAndId(SHOP, "pc-1")).thenReturn(Optional.of(pending()));
    ProfileChangeRequest rejected = pending();
    rejected.setStatus(ProfileChangeStatus.REJECTED);
    findAndModifyAnswers(rejected);

    assertEquals(ProfileChangeStatus.REJECTED,
        service.reject(USER, SHOP, "pc-1", "use your full name").getStatus());

    verify(guard).require(USER, SHOP, HrPermission.ADD_EDIT_EMPLOYEES);
    verifyNoInteractions(employeeService, mongoTx);
    verify(notificationService).notifyProfileChange(SHOP, WORKER,
        HrNotificationType.PROFILE_CHANGE_REJECTED, "pc-1",
        "Sri Ganesh Stores did not approve your profile change: use your full name");
  }

  @Test
  void theListNeedsAddEditEmployeesAndRefusesAnUnknownStatus() {
    service.list(USER, SHOP, null);
    verify(guard).require(USER, SHOP, HrPermission.ADD_EDIT_EMPLOYEES);

    assertThrows(ValidationException.class, () -> service.list(USER, SHOP, "LOST"));
  }
}
