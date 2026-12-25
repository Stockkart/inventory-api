package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrNotification;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.LeaveRequest;
import com.inventory.hr.domain.model.LeaveType;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.LeaveRequestStatus;
import com.inventory.hr.domain.model.enums.LeaveSystemDefault;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.rest.dto.request.RecordLeaveRequest;
import com.inventory.hr.rest.dto.response.LeaveRequestResponse;
import com.inventory.hr.utils.HrDateUtils;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Approving a cancellation of approved leave against a real replica set (team-app-fixes R8.4):
 * the leave becomes CANCELLED and the punched dates get their derived day back in one {@code
 * MongoTx} transaction, so a failure part-way leaves neither. Runs only with {@code
 * -Dstockkart.test.mongo.rs.uri=…}; each test has its own shop.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.rs.uri", matches = ".+")
class LeaveCancelApproveIT {

  private static final String OWNER = "owner-1";
  private static final AtomicInteger SHOPS = new AtomicInteger();
  private static HrMongoItSupport it;
  /** Two past working days in one month (never the default Sunday week-off). */
  private static LocalDate first;
  private static LocalDate second;

  @BeforeAll
  static void setUp() {
    it = HrMongoItSupport.onReplicaSet("leave_cancel");
    LocalDate d = HrDateUtils.today().minusDays(2);
    while (d.getDayOfWeek() == DayOfWeek.SUNDAY || d.plusDays(1).getDayOfWeek() == DayOfWeek.SUNDAY
        || d.getMonthValue() != d.plusDays(1).getMonthValue()) {
      d = d.minusDays(1);
    }
    first = d;
    second = d.plusDays(1);
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  private record Setup(String shop, Employee worker, String leaveId) {}

  /** A linked worker who punched in and out on {@link #first}, then had both days recorded as leave. */
  private static Setup approvedLeaveOverAPunchedDay() {
    String shop = "lc-shop-" + SHOPS.incrementAndGet();
    Employee worker = it.employee(shop, "EMP-1", "Asha", "login-" + shop);
    punch(shop, worker, first, LocalTime.of(9, 0), PunchDirection.IN);
    punch(shop, worker, first, LocalTime.of(18, 0), PunchDirection.OUT);
    String casual = it.types.ensureDefaults(shop).stream()
        .filter(t -> t.getSystemDefault() == LeaveSystemDefault.CASUAL)
        .map(LeaveType::getId).findFirst().orElseThrow();
    // the derived day the punches made, which recording the leave clears
    HrSettings settings = it.settings.effectiveSettings(shop);
    it.punchDays.rederiveDays(shop, worker, java.util.List.of(HrDateUtils.format(first)),
        settings);
    LeaveRequestResponse leave = it.leave.record(OWNER, shop, new RecordLeaveRequest(
        worker.getId(), casual, HrDateUtils.format(first), HrDateUtils.format(second), null,
        "wedding"));
    assertNull(day(shop, worker, first), "recording the leave clears the day");
    return new Setup(shop, worker, leave.getId());
  }

  private static void punch(String shop, Employee e, LocalDate date, LocalTime time,
      PunchDirection direction) {
    Punch p = new Punch();
    p.setShopId(shop);
    p.setEmployeeId(e.getId());
    p.setAt(date.atTime(time).atZone(HrDateUtils.ZONE).toInstant());
    p.setLocalDate(HrDateUtils.format(date));
    p.setSource(PunchSource.SELF);
    p.setDirection(direction);
    p.setDedupeKey("S:" + e.getId() + ":" + p.getAt().getEpochSecond());
    p.setCreatedAt(p.getAt());
    it.template.insert(p);
  }

  private static AttendanceDay day(String shop, Employee e, LocalDate date) {
    return it.template.findOne(Query.query(Criteria.where("shopId").is(shop).and("employeeId")
        .is(e.getId()).and("date").is(HrDateUtils.format(date))), AttendanceDay.class);
  }

  private static LeaveRequest leave(Setup s) {
    return it.template.findById(s.leaveId(), LeaveRequest.class);
  }

  private static long rows(String shop, HrNotificationType type) {
    return it.template.count(Query.query(Criteria.where("shopId").is(shop).and("type").is(type)),
        HrNotification.class);
  }

  @Test
  void approvingTheCancellationGivesThePunchedDayBackAndTellsBothSides() {
    Setup s = approvedLeaveOverAPunchedDay();

    LeaveRequestResponse asked = it.leave.cancelOwn(s.shop(), s.worker().getUserId(),
        s.leaveId(), "trip cancelled");
    assertEquals(LeaveRequestStatus.CANCEL_REQUESTED, asked.getStatus());
    assertEquals(1, rows(s.shop(), HrNotificationType.LEAVE_CANCEL_REQUESTED));
    // still approved leave while it waits: the day stays clear
    assertNull(day(s.shop(), s.worker(), first));

    LeaveRequestResponse done = it.leave.approveCancel(OWNER, s.shop(), s.leaveId(), null);

    assertEquals(LeaveRequestStatus.CANCELLED, done.getStatus());
    assertEquals(LeaveRequestStatus.CANCELLED, leave(s).getStatus());
    assertEquals("trip cancelled", leave(s).getCancelReason());
    AttendanceDay back = day(s.shop(), s.worker(), first);
    assertNotNull(back, "the punched day is derived again");
    assertEquals(AttendanceStatus.PRESENT, back.getStatus());
    assertEquals(AttendanceSource.SELF_CHECK_IN, back.getSource());
    assertEquals("09:00", back.getInTime());
    assertEquals("18:00", back.getOutTime());
    assertNull(day(s.shop(), s.worker(), second), "a day without punches stays unmarked");
    assertEquals(1, rows(s.shop(), HrNotificationType.LEAVE_CANCEL_APPROVED));
  }

  @Test
  void aFailureWhileReDerivingLeavesTheRequestAndTheDaysAsTheyWere() {
    Setup s = approvedLeaveOverAPunchedDay();
    it.leave.cancelOwn(s.shop(), s.worker().getUserId(), s.leaveId(), null);
    PunchDayService real = it.punchDays;
    PunchDayService failing = new PunchDayService() {
      @Override
      public Map<String, AttendanceDay> rederiveDays(String shopId, Employee employee,
          Collection<String> dates, HrSettings settings) {
        real.rederiveDays(shopId, employee, dates, settings); // writes the day, then fails
        throw new IllegalStateException("injected");
      }
    };
    ReflectionTestUtils.setField(it.leave, "punchDayService", failing);
    try {
      assertThrows(IllegalStateException.class,
          () -> it.leave.approveCancel(OWNER, s.shop(), s.leaveId(), null));
    } finally {
      ReflectionTestUtils.setField(it.leave, "punchDayService", real);
    }

    assertEquals(LeaveRequestStatus.CANCEL_REQUESTED, leave(s).getStatus());
    assertNull(day(s.shop(), s.worker(), first), "the derived day was rolled back too");
    assertEquals(0, rows(s.shop(), HrNotificationType.LEAVE_CANCEL_APPROVED));
  }

  @Test
  void keepingTheLeaveLeavesTheDaysAlone() {
    Setup s = approvedLeaveOverAPunchedDay();
    it.leave.cancelOwn(s.shop(), s.worker().getUserId(), s.leaveId(), null);

    LeaveRequestResponse kept = it.leave.keepLeave(OWNER, s.shop(), s.leaveId(), "busy week");

    assertEquals(LeaveRequestStatus.APPROVED, kept.getStatus());
    assertNull(leave(s).getCancelRequestedAt());
    assertEquals("busy week", leave(s).getCancelDecisionNote());
    assertNull(day(s.shop(), s.worker(), first));
    assertEquals(1, rows(s.shop(), HrNotificationType.LEAVE_CANCEL_KEPT));
  }
}
