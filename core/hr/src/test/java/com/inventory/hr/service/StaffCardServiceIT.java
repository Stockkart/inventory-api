package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrAuditEvent;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.HrAuditEventRepository;
import com.inventory.hr.domain.repository.PunchRepository;
import com.inventory.hr.rest.dto.request.PunchStaffCardRequest;
import com.inventory.hr.rest.dto.response.ScannedStaffCardResponse;
import com.inventory.hr.rest.dto.response.StaffCardResponse;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/** Staff QR cards against a real MongoDB: printing, replacing, scanning and the stored punch. */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class StaffCardServiceIT {

  private static final String MANAGER = "manager-1";
  private static HrMongoItSupport it;
  private static StaffCardService service;
  private static LocalDate today;
  private static int shops;

  private String shop;
  private Employee mohan;

  @BeforeAll
  static void setUpAll() {
    it = new HrMongoItSupport("staffcards");
    MongoRepositoryFactory repos = new MongoRepositoryFactory(it.template);
    HrAuditService audit = new HrAuditService();
    ReflectionTestUtils.setField(audit, "auditEventRepository",
        repos.getRepository(HrAuditEventRepository.class));
    ReflectionTestUtils.setField(audit, "metrics", it.metrics);
    service = new StaffCardService();
    ReflectionTestUtils.setField(service, "guard", mock(HrPermissionGuard.class));
    ReflectionTestUtils.setField(service, "mongoTemplate", it.template);
    ReflectionTestUtils.setField(service, "employeeRepository",
        repos.getRepository(EmployeeRepository.class));
    ReflectionTestUtils.setField(service, "punchRepository",
        repos.getRepository(PunchRepository.class));
    ReflectionTestUtils.setField(service, "settingsService", it.settings);
    ReflectionTestUtils.setField(service, "selfCheckIn", it.selfCheckIn);
    ReflectionTestUtils.setField(service, "punchDays", it.punchDays);
    ReflectionTestUtils.setField(service, "pairingService", it.pairings);
    ReflectionTestUtils.setField(service, "auditService", audit);
    ReflectionTestUtils.setField(service, "metrics", it.metrics);
    today = HrDateUtils.today();
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  @BeforeEach
  void setUp() {
    shop = "shop-card-" + ++shops;
    mohan = it.employee(shop, "EMP-001", "Mohan", null);
    at("09:05");
  }

  private static void at(String time) {
    service.setClock(Clock.fixed(LocalTime.parse(time).atDate(today).atZone(HrDateUtils.ZONE)
        .toInstant(), ZoneOffset.UTC));
  }

  private String card() {
    return service.cards(MANAGER, shop, List.of(mohan.getId())).get(0).getQrPayload();
  }

  private ScannedStaffCardResponse punch(String card, PunchDirection direction, String id) {
    return service.punch(MANAGER, shop, new PunchStaffCardRequest(card, direction, id));
  }

  private static String uuid() {
    return UUID.randomUUID().toString();
  }

  private List<Punch> punches() {
    return it.punchDays.punchesOf(shop, mohan.getId(), HrDateUtils.format(today));
  }

  private AttendanceDay day() {
    return it.template.findOne(Query.query(Criteria.where("shopId").is(shop).and("employeeId")
        .is(mohan.getId())), AttendanceDay.class);
  }

  private static ErrorCode refused(org.junit.jupiter.api.function.Executable call) {
    return assertThrows(BaseException.class, call).getErrorCode();
  }

  @Test
  void printingAgainGivesTheSameCardAndReplacingCancelsIt() {
    String first = card();
    assertEquals(first, card());

    StaffCardResponse replaced = service.replace(MANAGER, shop, mohan.getId());

    assertNotEquals(first, replaced.getQrPayload());
    assertEquals("Test Shop", replaced.getShopName());
    assertEquals(ErrorCode.HR_CARD_NOT_VALID, refused(() -> service.scan(MANAGER, shop, first)));
    assertEquals("Mohan", service.scan(MANAGER, shop, replaced.getQrPayload()).getName());
    List<HrAuditEvent> audit = it.template.find(
        Query.query(Criteria.where("shopId").is(shop)), HrAuditEvent.class);
    assertEquals(1, audit.size());
    String secret = replaced.getQrPayload().substring(replaced.getQrPayload().indexOf('.') + 1);
    assertFalse(audit.toString().contains(secret), "the audit row never holds the card's secret");
  }

  @Test
  void cardsAreOnlyForCurrentStaffOfThisShop() {
    Employee left = it.employee(shop, "EMP-002", "Ravi", null);
    left.setStatus(EmployeeStatus.EXITED);
    it.template.save(left);
    Employee other = it.employee(shop + "-other", "EMP-001", "Sita", null);

    List<StaffCardResponse> cards = service.cards(MANAGER, shop,
        List.of(left.getId(), other.getId(), mohan.getId()));

    assertEquals(List.of("Mohan"), cards.stream().map(StaffCardResponse::getName).toList());
    assertThrows(ResourceNotFoundException.class,
        () -> service.replace(MANAGER, shop, other.getId()));
    assertThrows(ValidationException.class, () -> service.cards(MANAGER, shop, List.of()));
  }

  @Test
  void aScanStoresNothingAndAConfirmedScanChecksInThenOut() {
    String card = card();
    ScannedStaffCardResponse seen = service.scan(MANAGER, shop, card);
    assertEquals(PunchDirection.IN, seen.getNextDirection());
    assertNull(seen.getReason());
    assertTrue(punches().isEmpty());

    ScannedStaffCardResponse in = punch(card, PunchDirection.IN, uuid());
    assertEquals(PunchDirection.IN, in.getPunched());
    assertEquals("09:05", in.getTime());
    at("18:10");
    ScannedStaffCardResponse out = punch(card, PunchDirection.OUT, uuid());

    assertEquals(List.of(new AttendanceSession("09:05", "18:10")), out.getSessions());
    Punch stored = punches().get(0);
    assertEquals(PunchSource.CARD, stored.getSource());
    assertEquals(MANAGER, stored.getScannedByUserId());
    assertEquals(AttendanceSource.CARD, day().getSource());
    assertEquals(AttendanceStatus.PRESENT, day().getStatus());
  }

  @Test
  void aResendIsStoredOnceAndASecondConfirmationOfTheSameDirectionIsRefused() {
    String card = card();
    String id = uuid();
    punch(card, PunchDirection.IN, id);

    assertEquals(PunchDirection.IN, punch(card, PunchDirection.IN, id).getPunched());
    assertEquals(ErrorCode.HR_CONCURRENT_UPDATE,
        refused(() -> punch(card, PunchDirection.IN, uuid())));
    assertEquals(1, punches().size());
  }

  /** Both confirmations at once: the error code of each, null for one that was stored. */
  private List<ErrorCode> together(String card, String firstId, String secondId)
      throws Exception {
    CyclicBarrier start = new CyclicBarrier(2);
    ExecutorService managers = Executors.newFixedThreadPool(2);
    try {
      List<Callable<ErrorCode>> calls = new ArrayList<>();
      for (String id : List.of(firstId, secondId)) {
        calls.add(() -> {
          start.await();
          try {
            punch(card, PunchDirection.IN, id);
            return null;
          } catch (BaseException e) {
            return e.getErrorCode();
          }
        });
      }
      List<ErrorCode> answers = new ArrayList<>();
      for (Future<ErrorCode> answer : managers.invokeAll(calls)) {
        answers.add(answer.get());
      }
      return answers;
    } finally {
      managers.shutdownNow();
    }
  }

  @Test
  void twoManagersConfirmingAtOnceStoreOneCheckIn() throws Exception {
    for (int i = 0; i < 50; i++) {
      setUp();

      List<ErrorCode> answers = together(card(), uuid(), uuid());

      assertEquals(1, punches().size());
      assertEquals(1, answers.stream().filter(ErrorCode.HR_CONCURRENT_UPDATE::equals).count());
      assertEquals(1, answers.stream().filter(Objects::isNull).count());
      assertEquals(List.of(new AttendanceSession("09:05", null)), day().getSessions());
    }
  }

  @Test
  void theSameConfirmationTwiceAtOnceIsStoredOnceAndBothSucceed() throws Exception {
    for (int i = 0; i < 50; i++) {
      setUp();
      String id = uuid();

      List<ErrorCode> answers = together(card(), id, id);

      assertEquals(1, punches().size());
      assertTrue(answers.stream().allMatch(Objects::isNull));
    }
  }

  @Test
  void aResendJustAfterMidnightAnswersTheStoredPunch() {
    String card = card();
    String id = uuid();
    at("23:59");
    punch(card, PunchDirection.IN, id);
    service.setClock(Clock.fixed(today.plusDays(1).atTime(0, 1).atZone(HrDateUtils.ZONE)
        .toInstant(), ZoneOffset.UTC));

    ScannedStaffCardResponse again = punch(card, PunchDirection.IN, id);

    assertEquals("23:59", again.getTime());
    assertEquals(1, it.template.count(
        Query.query(Criteria.where("employeeId").is(mohan.getId())), Punch.class));
  }

  @Test
  void anotherShopAPersonWhoLeftAndAnyOtherQrGetTheSameAnswer() {
    String card = card();
    assertEquals(ErrorCode.HR_CARD_NOT_VALID,
        refused(() -> service.scan(MANAGER, shop + "-other", card)));
    assertEquals(ErrorCode.HR_CARD_NOT_VALID, refused(() -> service.scan(MANAGER, shop, "hello")));
    Employee left = it.template.findById(mohan.getId(), Employee.class);
    left.setStatus(EmployeeStatus.EXITED);
    it.template.save(left);
    assertEquals(ErrorCode.HR_CARD_NOT_VALID, refused(() -> service.scan(MANAGER, shop, card)));
  }

  @Test
  void aDayMarkedByHandIsExplainedOnTheScanAndRefusedOnTheConfirmation() {
    String card = card();
    AttendanceDay marked = new AttendanceDay();
    marked.setShopId(shop);
    marked.setEmployeeId(mohan.getId());
    marked.setDate(HrDateUtils.format(today));
    marked.setStatus(AttendanceStatus.ABSENT);
    marked.setSource(AttendanceSource.MANUAL);
    it.template.insert(marked);

    assertEquals(ErrorCode.HR_DAY_MARKED_BY_HAND.getMessage(),
        service.scan(MANAGER, shop, card).getReason());
    assertEquals(ErrorCode.HR_DAY_MARKED_BY_HAND,
        refused(() -> punch(card, PunchDirection.IN, uuid())));
    assertTrue(punches().isEmpty());
  }

  @Test
  void printingAndScanningNeedTheirOwnPermissions() {
    HrPermissionGuard denied = mock(HrPermissionGuard.class);
    doThrow(new BaseException(ErrorCode.ACCESS_DENIED, "no")).when(denied)
        .require(anyString(), anyString(), any(HrPermission[].class));
    String card = card();
    Object allowed = ReflectionTestUtils.getField(service, "guard");
    ReflectionTestUtils.setField(service, "guard", denied);
    try {
      assertEquals(ErrorCode.ACCESS_DENIED, refused(() -> service.scan(MANAGER, shop, card)));
      assertEquals(ErrorCode.ACCESS_DENIED,
          refused(() -> punch(card, PunchDirection.IN, uuid())));
      assertEquals(ErrorCode.ACCESS_DENIED,
          refused(() -> service.cards(MANAGER, shop, List.of(mohan.getId()))));
      assertEquals(ErrorCode.ACCESS_DENIED,
          refused(() -> service.replace(MANAGER, shop, mohan.getId())));
    } finally {
      ReflectionTestUtils.setField(service, "guard", allowed);
    }
  }
}
