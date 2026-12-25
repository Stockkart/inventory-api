package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.hr.api.port.ShopNamePort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrAuditEvent;
import com.inventory.hr.domain.model.HrNotification;
import com.inventory.hr.domain.model.ProfileChangeRequest;
import com.inventory.hr.domain.model.enums.HrAuditAction;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import com.inventory.hr.domain.repository.ProfileChangeRequestRepository;
import com.inventory.hr.rest.dto.response.ProfileChangeRequestResponse;
import com.inventory.hr.validation.EmployeeValidator;
import com.inventory.hr.validation.ProfileChangeValidator;
import com.inventory.user.api.WorkerAccounts;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Profile change approval against a real replica set (team-app-fixes R10.2–R10.4): the request,
 * the account and the employee change in one {@code MongoTx} transaction, the database keeps one
 * open request per employee, and the manager's "profile requested" flag clears. The account side
 * is a stand-in that writes its own collection through the same database, so it joins the
 * transaction as the user module's repository does in the app. Runs only with {@code
 * -Dstockkart.test.mongo.rs.uri=…}; each test has its own shop.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.rs.uri", matches = ".+")
class ProfileChangeApproveIT {

  private static final String OWNER = "owner-1";
  private static final String ACCOUNTS = "it_worker_accounts";
  private static final AtomicInteger SHOPS = new AtomicInteger();
  private static HrMongoItSupport it;
  private static ProfileChangeService service;
  private static ProfileChangeRequestRepository repository;
  /** Set by a test to make the account write fail after it has written. */
  private static final AtomicBoolean FAIL_ACCOUNT = new AtomicBoolean();

  @BeforeAll
  static void setUp() {
    it = HrMongoItSupport.onReplicaSet("profile_change");
    repository = new MongoRepositoryFactory(it.template)
        .getRepository(ProfileChangeRequestRepository.class);
    service = new ProfileChangeService();
    ReflectionTestUtils.setField(service, "repository", repository);
    ReflectionTestUtils.setField(service, "mongoTemplate", it.template);
    ReflectionTestUtils.setField(service, "mongoTx", it.mongoTx);
    ReflectionTestUtils.setField(service, "guard", mock(HrPermissionGuard.class));
    ReflectionTestUtils.setField(service, "workerAccounts", new DatabaseAccounts());
    ReflectionTestUtils.setField(service, "employeeService", it.employees);
    ReflectionTestUtils.setField(service, "validator", new EmployeeValidator());
    ReflectionTestUtils.setField(service, "profileChangeValidator", new ProfileChangeValidator());
    ReflectionTestUtils.setField(service, "notificationService", it.notifications);
    ReflectionTestUtils.setField(service, "shopNamePort", (ShopNamePort) shopId -> "Test Shop");
    ReflectionTestUtils.setField(service, "queryRunner", new HrQueryRunner());
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  /** Accounts as documents of one collection, written with the shared template. */
  static final class DatabaseAccounts implements WorkerAccounts {
    @Override
    public Optional<AccountView> account(String userId) {
      Document d = it.template.findOne(Query.query(Criteria.where("_id").is(userId)),
          Document.class, ACCOUNTS);
      return Optional.ofNullable(d).map(x -> new AccountView(userId, x.getString("name"),
          x.getString("email"), x.getString("phone"), "WORKER", x.getString("shopId"), true));
    }

    @Override
    public AccountView updateProfile(String userId, String name, String phone) {
      it.template.updateFirst(Query.query(Criteria.where("_id").is(userId)),
          new Update().set("name", name).set("phone", phone), ACCOUNTS);
      if (FAIL_ACCOUNT.get()) {
        throw new IllegalStateException("injected after the account write");
      }
      return account(userId).orElseThrow();
    }

    @Override
    public List<OwnedShop> shopsOwnedBy(String ownerEmail) {
      return List.of();
    }

    @Override
    public boolean claimShop(String shopId, String userId) {
      return false;
    }

    @Override
    public boolean releaseShop(String shopId, String userId) {
      return false;
    }

    @Override
    public void addWorkerMembership(String shopId, String userId) {}

    @Override
    public boolean hasPhoto(String userId) {
      return false;
    }
  }

  private record Worker(String shop, Employee employee) {}

  /** A linked worker the manager has asked to complete their profile. */
  private static Worker worker() {
    String shop = "pc-shop-" + SHOPS.incrementAndGet();
    String userId = "login-" + shop;
    Employee e = it.employee(shop, "EMP-1", "Priya Sharma", userId);
    it.template.updateFirst(Query.query(Criteria.where("_id").is(e.getId())),
        new Update().set("phone", "9876543210").set("profileRequestedAt", Instant.now()),
        Employee.class);
    it.template.insert(new Document("_id", userId).append("name", "Priya Sharma")
        .append("phone", "9876543210").append("email", "p@example.com").append("shopId", shop),
        ACCOUNTS);
    return new Worker(shop, it.template.findById(e.getId(), Employee.class));
  }

  private static Employee reload(Worker w) {
    return it.template.findById(w.employee().getId(), Employee.class);
  }

  private static Document account(Worker w) {
    return it.template.findOne(Query.query(Criteria.where("_id").is(w.employee().getUserId())),
        Document.class, ACCOUNTS);
  }

  @Test
  void anApprovedChangeReachesTheAccountAndTheEmployeeAndAnswersTheProfileAsk() {
    Worker w = worker();

    ProfileChangeRequestResponse asked = service.submit(w.employee().getUserId(), w.employee(),
        "Priya S", "+91 98765 43211").orElseThrow();
    assertEquals(ProfileChangeStatus.PENDING, asked.getStatus());
    assertEquals("Priya Sharma", reload(w).getName(), "nothing applied before approval");
    assertEquals("Priya Sharma", account(w).getString("name"));

    ProfileChangeRequestResponse done = service.approve(OWNER, w.shop(), asked.getId(), null);

    assertEquals(ProfileChangeStatus.APPROVED, done.getStatus());
    Employee after = reload(w);
    assertEquals("Priya S", after.getName());
    assertEquals("9876543211", after.getPhone());
    assertNull(after.getProfileRequestedAt(), "the manager's ask is answered");
    assertEquals("Priya S", account(w).getString("name"));
    assertEquals("9876543211", account(w).getString("phone"));
    assertNotNull(it.template.findOne(Query.query(Criteria.where("shopId").is(w.shop())
        .and("action").is(HrAuditAction.EMPLOYEE_CHANGED)), HrAuditEvent.class));
    assertEquals(1, it.template.count(Query.query(Criteria.where("shopId").is(w.shop())
        .and("type").is(HrNotificationType.PROFILE_CHANGE_APPROVED)), HrNotification.class));
    assertEquals(1, it.template.count(Query.query(Criteria.where("shopId").is(w.shop())
        .and("type").is(HrNotificationType.PROFILE_CHANGE_REQUESTED)), HrNotification.class));
  }

  @Test
  void aFailureAfterTheAccountWriteLeavesEverythingAsItWas() {
    Worker w = worker();
    ProfileChangeRequestResponse asked = service.submit(w.employee().getUserId(), w.employee(),
        "Priya S", "9876543211").orElseThrow();
    FAIL_ACCOUNT.set(true);
    try {
      assertThrows(IllegalStateException.class,
          () -> service.approve(OWNER, w.shop(), asked.getId(), null));
    } finally {
      FAIL_ACCOUNT.set(false);
    }

    assertEquals(ProfileChangeStatus.PENDING, repository.findById(asked.getId()).orElseThrow()
        .getStatus());
    Employee after = reload(w);
    assertEquals("Priya Sharma", after.getName());
    assertNotNull(after.getProfileRequestedAt());
    assertEquals("Priya Sharma", account(w).getString("name"), "the account write rolled back");
  }

  @Test
  void theDatabaseKeepsOneOpenRequestPerEmployeeAndASecondEditReplacesIt() {
    Worker w = worker();
    ProfileChangeRequestResponse first = service.submit(w.employee().getUserId(), w.employee(),
        "Priya S", "9876543211").orElseThrow();
    ProfileChangeRequestResponse second = service.submit(w.employee().getUserId(), w.employee(),
        "Priya K", "9876543212").orElseThrow();

    // the first is withdrawn, its bell row gone; the second is the one open request
    assertEquals(ProfileChangeStatus.WITHDRAWN, repository.findById(first.getId()).orElseThrow()
        .getStatus());
    assertEquals("Priya K", repository.findById(second.getId()).orElseThrow()
        .getRequested().getName());
    assertEquals(1, it.template.count(Query.query(Criteria.where("shopId").is(w.shop())
        .and("type").is(HrNotificationType.PROFILE_CHANGE_REQUESTED)), HrNotification.class));
    // an approver acting on the first values cannot approve the second
    assertEquals(ErrorCode.HR_REQUEST_ALREADY_HANDLED,
        assertThrows(BaseException.class,
            () -> service.approve(OWNER, w.shop(), first.getId(), null)).getErrorCode());
    assertEquals("Priya Sharma", reload(w).getName());
    ProfileChangeRequest another = new ProfileChangeRequest(null, w.shop(),
        w.employee().getId(), w.employee().getUserId(),
        new ProfileChangeRequest.Details("X Y", "9000000000"),
        new ProfileChangeRequest.Details("Priya Sharma", "9876543210"),
        ProfileChangeStatus.PENDING, Instant.now(), Instant.now(), null, null, null);
    assertThrows(DuplicateKeyException.class, () -> repository.insert(another));
  }
}
