package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.HrNotification;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayrollRun;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.PayrollRunStatus;
import com.inventory.hr.domain.repository.HrSettingsRepository;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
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
 * Payroll-cycle reminders against a real MongoDB (payroll-cycle P3): the closing-soon window, the
 * review open and overdue reminders, sent once per shop and cycle however often the job runs, not
 * before 09:00 IST, and none for a finalised cycle or a shop that never ran payroll. Runs only
 * with {@code -Dstockkart.test.mongo.uri=…}.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class PayrollCycleJobIT {

  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
  private static HrMongoItSupport it;
  private static PayrollCycleJob job;

  @BeforeAll
  static void setUp() {
    it = new HrMongoItSupport("payrollcycle");
    MongoRepositoryFactory repos = new MongoRepositoryFactory(it.template);
    job = new PayrollCycleJob();
    ReflectionTestUtils.setField(job, "mongoTemplate", it.template);
    ReflectionTestUtils.setField(job, "settingsRepository",
        repos.getRepository(HrSettingsRepository.class));
    ReflectionTestUtils.setField(job, "notificationService", it.notifications);
    ReflectionTestUtils.setField(job, "metrics", it.metrics);
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  private static void at(int month, int day, int hour) {
    job.setClock(Clock.fixed(ZonedDateTime.of(2026, month, day, hour, 0, 0, 0, IST).toInstant(),
        IST));
  }

  private static List<HrNotification> rows(String shop, HrNotificationType type) {
    return it.template.find(Query.query(Criteria.where("shopId").is(shop).and("type").is(type)),
        HrNotification.class);
  }

  private static void settings(String shop, int startDay, int remind, int review) {
    HrSettings s = new HrSettings();
    s.setShopId(shop);
    s.setPayCycleStartDay(startDay);
    s.setLockReminderDays(remind);
    s.setReviewDays(review);
    it.template.insert(s);
  }

  private static void run(String shop, String period, PayrollRunStatus status) {
    PayrollRun r = new PayrollRun();
    r.setShopId(shop);
    r.setPeriod(period);
    r.setStatus(status);
    it.template.insert(r);
  }

  @Test
  void closingSoonGoesOutOnceInItsWindowToApproversAndLinkedWorkers() {
    String shop = "s-closing";
    // cycle 26 Nov – 25 Dec (period 2026-12), remind 2 days before
    settings(shop, 26, 2, 3);
    it.employee(shop, "EMP-001", "Asha", "asha");
    it.employee(shop, "EMP-002", "Bala", "bala");
    it.employee(shop, "EMP-003", "Chitra", null);

    at(12, 22, 10);
    job.remind(shop, java.time.LocalDate.of(2026, 12, 22));
    assertTrue(rows(shop, HrNotificationType.ATTENDANCE_CLOSING_SOON).isEmpty());

    at(12, 23, 10);
    job.remind(shop, java.time.LocalDate.of(2026, 12, 23));
    job.remind(shop, java.time.LocalDate.of(2026, 12, 24));
    job.remind(shop, java.time.LocalDate.of(2026, 12, 25));

    List<HrNotification> approvers = rows(shop, HrNotificationType.ATTENDANCE_CLOSING_SOON);
    assertEquals(1, approvers.size());
    assertEquals("Attendance for December closes at the end of 25 Dec. Approve leave and mark "
        + "attendance before then.", approvers.get(0).getText());
    List<HrNotification> workers = rows(shop, HrNotificationType.LEAVE_DEADLINE_SOON);
    assertEquals(2, workers.size());
    assertEquals("Ask for any leave for December before the end of 25 Dec.",
        workers.get(0).getText());
  }

  @Test
  void reviewOpenThenOverdueOnceEachOnlyForAShopThatRunsPayrollAndIsNotFinalised() {
    String shop = "s-review";
    settings(shop, 1, 0, 3);
    it.employee(shop, "EMP-001", "Asha", "asha");
    run(shop, "2026-10", PayrollRunStatus.FINALISED);

    // November closed on 30 Nov; review to 3 Dec
    job.remind(shop, java.time.LocalDate.of(2026, 12, 1));
    job.remind(shop, java.time.LocalDate.of(2026, 12, 3));
    List<HrNotification> open = rows(shop, HrNotificationType.PAYROLL_REVIEW_OPEN);
    assertEquals(1, open.size());
    assertEquals("November payroll is ready to review. Submit it by 3 Dec.", open.get(0).getText());
    assertTrue(rows(shop, HrNotificationType.PAYROLL_REVIEW_OVERDUE).isEmpty());

    job.remind(shop, java.time.LocalDate.of(2026, 12, 4));
    job.remind(shop, java.time.LocalDate.of(2026, 12, 9));
    List<HrNotification> overdue = rows(shop, HrNotificationType.PAYROLL_REVIEW_OVERDUE);
    assertEquals(1, overdue.size());
    assertEquals("November payroll is past its review date (3 Dec). Check it and submit.",
        overdue.get(0).getText());
    // lockReminderDays 0: no closing-soon reminder at all
    assertTrue(rows(shop, HrNotificationType.ATTENDANCE_CLOSING_SOON).isEmpty());
  }

  @Test
  void aFinalisedCycleOrAShopWithoutPayrollGetsNoReviewReminder() {
    String finalised = "s-done";
    settings(finalised, 1, 0, 3);
    it.employee(finalised, "EMP-001", "Asha", "asha");
    run(finalised, "2026-11", PayrollRunStatus.FINALISED);
    String noPayroll = "s-nopayroll";
    settings(noPayroll, 1, 0, 3);
    it.employee(noPayroll, "EMP-001", "Bala", "bala");

    for (String shop : List.of(finalised, noPayroll)) {
      job.remind(shop, java.time.LocalDate.of(2026, 12, 2));
      job.remind(shop, java.time.LocalDate.of(2026, 12, 8));
      assertTrue(rows(shop, HrNotificationType.PAYROLL_REVIEW_OPEN).isEmpty(), shop);
      assertTrue(rows(shop, HrNotificationType.PAYROLL_REVIEW_OVERDUE).isEmpty(), shop);
    }
  }

  @Test
  void nothingGoesOutBeforeNineInTheMorning() {
    String shop = "s-early";
    settings(shop, 26, 2, 3);
    it.employee(shop, "EMP-001", "Asha", "asha");

    at(12, 24, 8);
    job.runOnce();
    assertTrue(rows(shop, HrNotificationType.ATTENDANCE_CLOSING_SOON).isEmpty());
    at(12, 24, 9);
    job.runOnce();
    assertEquals(1, rows(shop, HrNotificationType.ATTENDANCE_CLOSING_SOON).size());
  }
}
