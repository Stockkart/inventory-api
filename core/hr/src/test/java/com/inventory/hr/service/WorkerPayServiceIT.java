package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrNotification;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.PayrollRun;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.domain.repository.PayrollRunRepository;
import com.inventory.hr.rest.dto.request.CreatePayrollRunRequest;
import com.inventory.hr.rest.dto.request.PayQueryRequest;
import com.inventory.hr.rest.dto.response.MyPayslipResponse;
import com.inventory.hr.rest.dto.response.WorkerPayResponse;
import com.inventory.hr.rest.dto.response.WorkerPayslipResponse;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.PayCycle;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * My pay in the Team app against a real MongoDB (team-app-pay A2–A6): only the worker's own
 * finalised payslips, the payslip-ready alert on finalise, the salary-paid text, the pay answer
 * (salary, advance, days so far, month under review) and the "something wrong" note with its
 * rules. Runs only with {@code -Dstockkart.test.mongo.uri=…}.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class WorkerPayServiceIT {

  private static HrMongoItSupport it;
  private static WorkerPayService service;
  private static WorkerPairingService pairing;
  private static PayAlerts alerts;

  @BeforeAll
  static void setUp() {
    it = new HrMongoItSupport("worker_pay");
    MongoRepositoryFactory repos = new MongoRepositoryFactory(it.template);
    pairing = mock(WorkerPairingService.class);
    alerts = new PayAlerts();
    ReflectionTestUtils.setField(alerts, "mongoTemplate", it.template);
    ReflectionTestUtils.setField(alerts, "notificationService", it.notifications);
    ReflectionTestUtils.setField(it.payroll, "payAlerts", alerts);

    service = new WorkerPayService();
    ReflectionTestUtils.setField(service, "workerPairingService", pairing);
    ReflectionTestUtils.setField(service, "settingsService", it.settings);
    ReflectionTestUtils.setField(service, "payslipService", it.payslips);
    ReflectionTestUtils.setField(service, "advanceService", it.advances);
    ReflectionTestUtils.setField(service, "inputReader",
        ReflectionTestUtils.getField(it.payroll, "inputReader"));
    ReflectionTestUtils.setField(service, "runRepository",
        repos.getRepository(PayrollRunRepository.class));
    ReflectionTestUtils.setField(service, "notificationService", it.notifications);
    ReflectionTestUtils.setField(service, "mongoTemplate", it.template);
    ReflectionTestUtils.setField(service, "queryRunner",
        ReflectionTestUtils.getField(it.payroll, "queryRunner"));
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  private static Employee linked(String shop, String code, String name, String userId) {
    Employee e = it.paidEmployee(shop, code, name, "2025-01-01", "2025-01", "18000");
    e.setUserId(userId);
    it.template.save(e);
    when(pairing.linkedActiveEmployee(userId)).thenReturn(
        it.template.findById(e.getId(), Employee.class));
    return e;
  }

  private static String period(YearMonth m) {
    return m.toString();
  }

  private static List<HrNotification> rows(String shop, HrNotificationType type) {
    return it.template.find(Query.query(Criteria.where("shopId").is(shop).and("type").is(type)),
        HrNotification.class);
  }

  @Test
  void aWorkerSeesOnlyTheirOwnFinalisedPayslipsAndIsToldWhenOneIsReady() {
    String shop = "s-own";
    Employee asha = linked(shop, "EMP-001", "Asha", "u-asha");
    Employee bala = it.paidEmployee(shop, "EMP-002", "Bala", "2025-01-01", "2025-01", "15000");
    PayrollRun october = it.finalisedRun(shop, "2025-10", asha, bala);

    List<MyPayslipResponse> mine = service.payslips("u-asha");
    assertEquals(List.of("2025-10"), mine.stream().map(MyPayslipResponse::getPeriod).toList());

    WorkerPayslipResponse slip = service.payslip("u-asha", mine.get(0).getLineId());
    assertEquals("2025-10", slip.getPeriod());
    assertEquals(0, new BigDecimal("18000").compareTo(slip.getGross()));
    assertTrue(service.payslipPdf("u-asha", mine.get(0).getLineId()).bytes().length > 1000);

    PayrollLine balas = it.template.findOne(Query.query(Criteria.where("runId")
        .is(october.getId()).and("employeeId").is(bala.getId())), PayrollLine.class);
    assertThrows(ResourceNotFoundException.class,
        () -> service.payslip("u-asha", balas.getId()));

    // only Asha has a login: one alert, for her
    List<HrNotification> ready = rows(shop, HrNotificationType.PAYSLIP_READY);
    assertEquals(1, ready.size());
    assertEquals("u-asha", ready.get(0).getRecipientUserId());
    assertEquals("Your payslip for October 2025 is ready.", ready.get(0).getText());
  }

  @Test
  void aDraftMonthIsNotAPayslip() {
    String shop = "s-draft";
    Employee asha = linked(shop, "EMP-001", "Asha", "u-asha-draft");
    it.markMonthPresent(shop, asha, YearMonth.of(2025, 9));
    CreatePayrollRunRequest create = new CreatePayrollRunRequest();
    create.setPeriod("2025-09");
    String runId = it.payroll.create("owner", shop, create).getId();
    PayrollLine draft = it.template.findOne(Query.query(Criteria.where("runId").is(runId)),
        PayrollLine.class);

    assertTrue(service.payslips("u-asha-draft").isEmpty());
    assertThrows(ResourceNotFoundException.class,
        () -> service.payslip("u-asha-draft", draft.getId()));
  }

  @Test
  void theSalaryPaidAlertNamesTheMonthMethodAndDay() {
    String shop = "s-paid";
    Employee asha = linked(shop, "EMP-001", "Asha", "u-asha-paid");

    alerts.salaryPaid(shop, "2026-11", List.of(asha.getId()), HrPaymentMethod.UPI,
        LocalDate.of(2026, 12, 3));

    List<HrNotification> paid = rows(shop, HrNotificationType.SALARY_PAID);
    assertEquals("Your salary for November 2026 was paid (UPI) on 3 Dec 2026.",
        paid.get(0).getText());
  }

  @Test
  void thePayAnswerHasTheSalaryTheDaysSoFarAndTheMonthUnderReview() {
    String shop = "s-pay";
    linked(shop, "EMP-001", "Asha", "u-asha-pay");
    int startDay = PayCycle.startDay(it.settings.effectiveSettings(shop));
    YearMonth current = PayCycle.periodOf(HrDateUtils.today(), startDay);

    // never run payroll: no review prompt
    WorkerPayResponse before = service.pay("u-asha-pay");
    assertNull(before.getReview());
    assertEquals(PayType.MONTHLY, before.getSalary().getPayType());
    assertEquals(0, new BigDecimal("18000").compareTo(before.getSalary().getMonthly()));
    assertTrue(before.getSalary().getSplit().isEmpty());
    assertNull(before.getAdvance());
    assertEquals(period(current), before.getMonth().getPeriod());
    assertNotNull(before.getMonth().getDays());

    // last month has a draft run: it is under review
    CreatePayrollRunRequest create = new CreatePayrollRunRequest();
    create.setPeriod(period(current.minusMonths(1)));
    it.payroll.create("owner", shop, create);
    WorkerPayResponse during = service.pay("u-asha-pay");
    assertEquals(period(current.minusMonths(1)), during.getReview().getPeriod());
  }

  /** Team-app-fixes R11: the month carries the dates behind its counts, leave named by type. */
  @Test
  void theMonthListsTheLeaveDatesWithTheTypeName() {
    String shop = "s-dates";
    Employee asha = linked(shop, "EMP-001", "Asha", "u-asha-dates");
    int startDay = PayCycle.startDay(it.settings.effectiveSettings(shop));
    LocalDate today = HrDateUtils.today();
    PayCycle.Range cycle = PayCycle.range(PayCycle.periodOf(today, startDay), startDay);
    LocalDate day = today;
    while (day.getDayOfWeek() == java.time.DayOfWeek.SUNDAY && day.isAfter(cycle.from())) {
      day = day.minusDays(1);
    }
    org.junit.jupiter.api.Assumptions.assumeTrue(day.getDayOfWeek() != java.time.DayOfWeek.SUNDAY,
        "no working day yet in this salary month");
    String casual = it.types.ensureDefaults(shop).stream()
        .filter(t -> t.getSystemDefault()
            == com.inventory.hr.domain.model.enums.LeaveSystemDefault.CASUAL)
        .findFirst().orElseThrow().getId();
    String date = HrDateUtils.format(day);
    it.leave.record("owner", shop, new com.inventory.hr.rest.dto.request.RecordLeaveRequest(
        asha.getId(), casual, date, date, null, "errand"));

    WorkerPayResponse.Dates dates = service.pay("u-asha-dates").getMonth().getDates();

    assertEquals(List.of(new WorkerPayResponse.LeaveDate(date, "Casual", true, false)),
        dates.getLeave());
    assertTrue(!dates.getUnmarked().contains(date));
  }

  @Test
  void somethingWrongGoesToThePayrollPeopleWithinItsRules() {
    String shop = "s-query";
    linked(shop, "EMP-001", "Asha", "u-asha-q");
    int startDay = PayCycle.startDay(it.settings.effectiveSettings(shop));
    YearMonth last = PayCycle.periodOf(HrDateUtils.today(), startDay).minusMonths(1);
    CreatePayrollRunRequest create = new CreatePayrollRunRequest();
    create.setPeriod(period(last));
    it.payroll.create("owner", shop, create);
    PayCycle.Range range = PayCycle.range(last, startDay);

    PayQueryRequest q = new PayQueryRequest();
    q.setPeriod(period(last));
    q.setDate(range.fromText());
    q.setNote("  I was present  ");
    service.query("u-asha-q", q);

    List<HrNotification> sent = rows(shop, HrNotificationType.PAY_QUERY);
    assertEquals(1, sent.size());
    assertTrue(sent.get(0).getText().startsWith("Asha about "), sent.get(0).getText());
    assertTrue(sent.get(0).getText().endsWith(": I was present"), sent.get(0).getText());

    q.setDate(range.to().plusDays(1).toString());
    assertThrows(ValidationException.class, () -> service.query("u-asha-q", q));
    q.setDate(null);
    q.setNote(" ");
    assertThrows(ValidationException.class, () -> service.query("u-asha-q", q));
    q.setNote("x");
    q.setPeriod(period(last.minusMonths(1)));
    assertThrows(BaseException.class, () -> service.query("u-asha-q", q));

    // five a day
    q.setPeriod(period(last));
    for (int i = 0; i < 4; i++) {
      service.query("u-asha-q", q);
    }
    BaseException limit = assertThrows(BaseException.class, () -> service.query("u-asha-q", q));
    assertEquals("You have sent 5 notes today. Try again tomorrow", limit.getMessage());
  }
}
