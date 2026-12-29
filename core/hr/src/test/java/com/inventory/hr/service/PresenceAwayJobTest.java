package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PresenceEvent;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.OutsideAction;
import com.inventory.hr.domain.model.enums.PresenceEventKind;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.PresenceEventRepository;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.metrics.MetricsWrapper;
import com.mongodb.client.result.UpdateResult;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** Away alerts job (away-alerts L4.3). */
@ExtendWith(MockitoExtension.class)
class PresenceAwayJobTest {

  private static final String SHOP = "66b000000000000000000001";
  private static final String EMPLOYEE = "66e000000000000000000001";
  private static final LocalDate DAY = LocalDate.of(2026, 12, 29);

  @Mock private MongoTemplate mongoTemplate;
  @Mock private HrSettingsService settingsService;
  @Mock private EmployeeRepository employeeRepository;
  @Mock private PunchDayService punchDays;
  @Mock private PresenceEventRepository eventRepository;
  @Mock private HrNotificationService notificationService;
  @Mock private MetricsWrapper metrics;
  @InjectMocks private PresenceAwayJob job;

  private HrSettings settings;
  private Employee employee;
  private final List<PresenceEvent> events = new ArrayList<>();

  private static Instant at(String hhmm) {
    return DAY.atTime(LocalTime.parse(hhmm)).atZone(HrDateUtils.ZONE).toInstant();
  }

  @BeforeEach
  void setUp() {
    settings = HrSettingsService.withDefaults(null, SHOP);
    HrSettings.AttendanceCapture c = new HrSettings.AttendanceCapture(false, true, true, 12.97,
        77.59, 100, OutsideAction.BLOCK);
    c.setAwayAlerts(new HrSettings.AwayAlerts(true, 10, true, true, true));
    settings.setAttendanceCapture(HrSettingsService.captureWithDefaults(c));
    employee = new Employee();
    employee.setId(EMPLOYEE);
    employee.setShopId(SHOP);
    employee.setName("Ravi Kumar");
    employee.setUserId("login-ravi");
    lenient().when(settingsService.effectiveSettings(SHOP)).thenReturn(settings);
    lenient().when(employeeRepository.findByShopIdAndId(SHOP, EMPLOYEE))
        .thenReturn(Optional.of(employee));
    Punch in = new Punch();
    in.setId("in");
    in.setAt(at("09:00"));
    lenient().when(punchDays.punchesOf(eq(SHOP), eq(EMPLOYEE), anyString()))
        .thenReturn(List.of(in));
    // the candidate query: LEFT events (the partial index's rows)
    lenient().when(mongoTemplate.find(any(Query.class), eq(PresenceEvent.class)))
        .thenAnswer(i -> events.stream().filter(e -> e.getKind() == PresenceEventKind.LEFT)
            .toList());
    lenient().when(eventRepository.findRange(eq(SHOP), eq(EMPLOYEE), any(), any()))
        .thenAnswer(i -> List.copyOf(events));
    lenient().when(mongoTemplate.updateFirst(any(Query.class), any(Update.class),
        eq(PresenceEvent.class))).thenReturn(UpdateResult.acknowledged(1, 1L, null));
  }

  private PresenceEvent event(String id, PresenceEventKind kind, String hhmm) {
    PresenceEvent e = new PresenceEvent();
    e.setId("doc-" + id);
    e.setShopId(SHOP);
    e.setEmployeeId(EMPLOYEE);
    e.setEventId(id);
    e.setKind(kind);
    e.setAt(at(hhmm));
    events.add(e);
    return e;
  }

  @Test
  void aStretchThatReachedTheLimitAlertsApproversAndTheWorker() {
    event("a", PresenceEventKind.LEFT, "14:05");

    assertEquals(1, job.alertDue(at("14:16")));

    verify(notificationService).notifyPresenceAway(SHOP, HrNotificationType.PRESENCE_AWAY, null,
        "Ravi Kumar left the shop area at 14:05");
    verify(notificationService).notifyPresenceAway(SHOP, HrNotificationType.PRESENCE_AWAY_SELF,
        "login-ravi", "You left the shop area at 14:05. Check out if you are leaving.");
  }

  @Test
  void theCandidateQueryRepeatsThePartialIndexFilter() {
    job.alertDue(at("14:16"));
    ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).find(q.capture(), eq(PresenceEvent.class));
    Document filter = q.getValue().getQueryObject();
    assertEquals("LEFT", filter.get("kind"));
    assertTrue(filter.containsKey("notifiedAt") && filter.get("notifiedAt") == null);
    assertTrue(filter.containsKey("settledAt") && filter.get("settledAt") == null);
    assertTrue(filter.containsKey("at"));
    assertEquals(PresenceAwayJob.BATCH, q.getValue().getLimit());
  }

  @Test
  void notYetLongEnoughWaitsWithoutSettling() {
    event("a", PresenceEventKind.LEFT, "14:05");
    assertEquals(0, job.alertDue(at("14:14")));
    verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class),
        eq(PresenceEvent.class));
    verify(notificationService, never()).notifyPresenceAway(any(), any(), any(), any());
  }

  @Test
  void aLostClaimSendsNothing() {
    event("a", PresenceEventKind.LEFT, "14:05");
    when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(PresenceEvent.class)))
        .thenReturn(UpdateResult.acknowledged(0, 0L, null));
    assertEquals(0, job.alertDue(at("14:16")));
    verify(notificationService, never()).notifyPresenceAway(any(), any(), any(), any());
  }

  @Test
  void anEndedStretchIsSettledAndNotAlerted() {
    event("a", PresenceEventKind.LEFT, "14:05");
    event("b", PresenceEventKind.RETURNED, "14:30");
    assertEquals(0, job.alertDue(at("14:40")));
    ArgumentCaptor<Update> u = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).updateFirst(any(Query.class), u.capture(), eq(PresenceEvent.class));
    assertTrue(u.getValue().getUpdateObject().get("$set", Document.class)
        .containsKey("settledAt"));
    verify(notificationService, never()).notifyPresenceAway(any(), any(), any(), any());
  }

  @Test
  void theShopsSwitchesChooseWhoIsTold() {
    event("a", PresenceEventKind.LEFT, "14:05");
    settings.getAttendanceCapture().setAwayAlerts(
        new HrSettings.AwayAlerts(true, 10, false, true, true));
    employee.setUserId(null);
    // approvers off, worker without a login: the stretch is claimed, nobody is told
    assertEquals(1, job.alertDue(at("14:16")));
    verify(notificationService, never()).notifyPresenceAway(any(), any(), any(), any());
  }

  @Test
  void outsideWorkHoursWaitsWhenOnlyWorkHoursCount() {
    event("a", PresenceEventKind.LEFT, "21:10");
    assertEquals(0, job.alertDue(at("21:30")));
    settings.getAttendanceCapture().setAwayAlerts(
        new HrSettings.AwayAlerts(true, 10, true, true, false));
    assertEquals(1, job.alertDue(at("21:30")));
  }

  @Test
  void aLeftOutEmployeeOrAShopWithTheAlertsOffIsSettled() {
    event("a", PresenceEventKind.LEFT, "14:05");
    employee.setAwayAlertsExempt(true);
    assertEquals(0, job.alertDue(at("14:16")));
    employee.setAwayAlertsExempt(false);
    settings.getAttendanceCapture().setLocationCheck(false);
    assertEquals(0, job.alertDue(at("14:16")));
    verify(mongoTemplate, times(2)).updateFirst(any(Query.class), any(Update.class),
        eq(PresenceEvent.class));
    verify(notificationService, never()).notifyPresenceAway(any(), any(), any(), any());
  }

  @Test
  void theJobDoesNothingWhenSwitchedOff() {
    org.springframework.test.util.ReflectionTestUtils.setField(job, "enabled", false);
    job.run();
    verify(mongoTemplate, never()).find(any(Query.class), eq(PresenceEvent.class));
  }

  @Test
  void theWindowIsADayAndStartsAtTheShortestLimit() {
    assertEquals(Duration.ofHours(24), PresenceAwayJob.WINDOW);
  }
}
