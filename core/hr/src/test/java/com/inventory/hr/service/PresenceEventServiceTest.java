package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.DevicePairing;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PresenceEvent;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.OutsideAction;
import com.inventory.hr.domain.model.enums.PairingStatus;
import com.inventory.hr.domain.model.enums.PresenceEventKind;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.PresenceEventRepository;
import com.inventory.hr.rest.dto.request.PresenceEventsRequest;
import com.inventory.hr.rest.dto.response.PresenceEventsResponse;
import com.inventory.metrics.MetricsWrapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;

/** Away alerts events (away-alerts L4.1). */
@ExtendWith(MockitoExtension.class)
class PresenceEventServiceTest {

  private static final String SHOP = "66b000000000000000000001";
  private static final String EMPLOYEE = "66e000000000000000000001";
  private static final Instant NOW = Instant.parse("2026-12-29T08:30:00Z");

  @Mock private HrSettingsService settingsService;
  @Mock private EmployeeRepository employeeRepository;
  @Mock private PunchDayService punchDays;
  @Mock private PresenceEventRepository repository;
  @Mock private MongoTemplate mongoTemplate;
  @Mock private AppRateLimiter rateLimiter;
  @Mock private MetricsWrapper metrics;
  @InjectMocks private PresenceEventService service;

  private DevicePairing pairing;
  private HrSettings settings;
  private Employee employee;

  @BeforeEach
  void setUp() {
    service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
    pairing = new DevicePairing();
    pairing.setId("66p000000000000000000001");
    pairing.setShopId(SHOP);
    pairing.setEmployeeId(EMPLOYEE);
    pairing.setStatus(PairingStatus.ACTIVE);
    settings = HrSettingsService.withDefaults(null, SHOP);
    HrSettings.AttendanceCapture c = new HrSettings.AttendanceCapture(false, true, true, 12.97,
        77.59, 100, OutsideAction.BLOCK);
    c.setAwayAlerts(new HrSettings.AwayAlerts(true, 10, true, true, true));
    settings.setAttendanceCapture(HrSettingsService.captureWithDefaults(c));
    employee = new Employee();
    employee.setId(EMPLOYEE);
    employee.setShopId(SHOP);
    employee.setName("Ravi Kumar");
    lenient().when(rateLimiter.tryAcquirePresence(anyString())).thenReturn(true);
    lenient().when(settingsService.effectiveSettings(SHOP)).thenReturn(settings);
    lenient().when(employeeRepository.findByShopIdAndId(SHOP, EMPLOYEE))
        .thenReturn(Optional.of(employee));
  }

  private static PresenceEventsRequest.Event event(String kind, Instant phoneTime) {
    PresenceEventsRequest.Event e = new PresenceEventsRequest.Event();
    e.setEventId(UUID.randomUUID().toString());
    e.setKind(kind);
    e.setPhoneTime(phoneTime.toString());
    e.setDistanceMetres(180);
    e.setAccuracyMetres(15);
    return e;
  }

  private static PresenceEventsRequest request(PresenceEventsRequest.Event... events) {
    PresenceEventsRequest r = new PresenceEventsRequest();
    r.setEvents(new ArrayList<>(List.of(events)));
    return r;
  }

  private static Punch punch(Instant at) {
    Punch p = new Punch();
    p.setId(at.toString());
    p.setAt(at);
    return p;
  }

  private void checkedInFrom(Instant in) {
    lenient().when(punchDays.punchesOf(eq(SHOP), eq(EMPLOYEE), anyString()))
        .thenReturn(List.of(punch(in)));
  }

  @Test
  void anEventWhileCheckedInIsStoredWithThePhonesTimeAndNoCoordinates() {
    checkedInFrom(NOW.minus(Duration.ofHours(2)));
    Instant phoneTime = NOW.minus(Duration.ofMinutes(3));

    PresenceEventsResponse r = service.record(pairing, request(event("LEFT", phoneTime)));

    assertEquals(new PresenceEventsResponse(1, 0, 0), r);
    ArgumentCaptor<PresenceEvent> saved = ArgumentCaptor.forClass(PresenceEvent.class);
    verify(repository).insert(saved.capture());
    PresenceEvent e = saved.getValue();
    assertEquals(SHOP, e.getShopId());
    assertEquals(EMPLOYEE, e.getEmployeeId());
    assertEquals(pairing.getId(), e.getPairingId());
    assertEquals(PresenceEventKind.LEFT, e.getKind());
    assertEquals(phoneTime, e.getAt());
    assertEquals(phoneTime, e.getPhoneTime());
    assertEquals(NOW, e.getReceivedAt());
    assertEquals(180, e.getDistanceMetres());
    assertEquals(15, e.getAccuracyMetres());
    assertNull(e.getMock());
    assertNull(e.getNotifiedAt());
  }

  @Test
  void aResendIsADuplicate() {
    checkedInFrom(NOW.minus(Duration.ofHours(2)));
    when(repository.insert(any(PresenceEvent.class))).thenThrow(new DuplicateKeyException("dup"));
    assertEquals(new PresenceEventsResponse(0, 1, 0),
        service.record(pairing, request(event("RETURNED", NOW))));
  }

  @Test
  void anEventOutsideACheckInIsIgnored() {
    checkedInFrom(NOW.minus(Duration.ofMinutes(5)));
    assertEquals(new PresenceEventsResponse(0, 0, 1),
        service.record(pairing, request(event("LEFT", NOW.minus(Duration.ofMinutes(10))))));
    verify(repository, never()).insert(any(PresenceEvent.class));
  }

  @Test
  void everythingIsIgnoredWhenAwayAlertsAreOffOrTheEmployeeIsLeftOut() {
    employee.setAwayAlertsExempt(true);
    assertEquals(new PresenceEventsResponse(0, 0, 2), service.record(pairing,
        request(event("LEFT", NOW), event("RETURNED", NOW))));
    employee.setAwayAlertsExempt(false);
    // a switch left on after the Attendance app was turned off is not in force
    settings.getAttendanceCapture().setBiometricApp(false);
    assertEquals(new PresenceEventsResponse(0, 0, 1),
        service.record(pairing, request(event("LEFT", NOW))));
    verify(repository, never()).insert(any(PresenceEvent.class));
    verify(punchDays, never()).punchesOf(anyString(), anyString(), anyString());
  }

  @Test
  void aPhoneTimeOutsideThePunchWindowIsReplacedByTheServerTime() {
    assertEquals(NOW, PresenceEventService.atFor(NOW.plus(Duration.ofMinutes(6)), NOW));
    assertEquals(NOW.plus(Duration.ofMinutes(5)),
        PresenceEventService.atFor(NOW.plus(Duration.ofMinutes(5)), NOW));
    assertEquals(NOW.minus(Duration.ofHours(24)),
        PresenceEventService.atFor(NOW.minus(Duration.ofHours(24)), NOW));
    assertEquals(NOW, PresenceEventService.atFor(NOW.minus(Duration.ofHours(25)), NOW));
  }

  @Test
  void theRateLimitRefusesBeforeAnyWork() {
    when(rateLimiter.tryAcquirePresence(pairing.getId())).thenReturn(false);
    BaseException e = assertThrows(BaseException.class,
        () -> service.record(pairing, request(event("LEFT", NOW))));
    assertEquals(ErrorCode.HR_TOO_MANY_ATTEMPTS, e.getErrorCode());
    verify(settingsService, never()).effectiveSettings(anyString());
  }

  @Test
  void shapesAreChecked() {
    assertThrows(ValidationException.class, () -> PresenceEventService.validate(null, NOW));
    assertThrows(ValidationException.class,
        () -> PresenceEventService.validate(request(), NOW));
    PresenceEventsRequest.Event[] many = new PresenceEventsRequest.Event[21];
    for (int i = 0; i < many.length; i++) {
      many[i] = event("LEFT", NOW);
    }
    assertThrows(ValidationException.class,
        () -> PresenceEventService.validate(request(many), NOW));
    assertEquals(20, PresenceEventService.validate(
        request(java.util.Arrays.copyOf(many, 20)), NOW).size());

    PresenceEventsRequest.Event badKind = event("AWAY", NOW);
    assertThrows(ValidationException.class,
        () -> PresenceEventService.validate(request(badKind), NOW));
    PresenceEventsRequest.Event noKind = event("LEFT", NOW);
    noKind.setKind(null);
    assertThrows(ValidationException.class,
        () -> PresenceEventService.validate(request(noKind), NOW));
    PresenceEventsRequest.Event badTime = event("LEFT", NOW);
    badTime.setPhoneTime("yesterday");
    assertThrows(ValidationException.class,
        () -> PresenceEventService.validate(request(badTime), NOW));
    PresenceEventsRequest.Event longId = event("LEFT", NOW);
    longId.setEventId("a".repeat(65));
    assertThrows(ValidationException.class,
        () -> PresenceEventService.validate(request(longId), NOW));
    PresenceEventsRequest.Event oddId = event("LEFT", NOW);
    oddId.setEventId("id with spaces");
    assertThrows(ValidationException.class,
        () -> PresenceEventService.validate(request(oddId), NOW));
    PresenceEventsRequest.Event negative = event("LEFT", NOW);
    negative.setDistanceMetres(-1);
    assertThrows(ValidationException.class,
        () -> PresenceEventService.validate(request(negative), NOW));
    PresenceEventsRequest.Event mock = event("RETURNED", NOW);
    mock.setMock(true);
    assertTrue(PresenceEventService.validate(request(mock), NOW).get(0).mock());
  }

  @Test
  void theRuleUsesTheEmployeesHoursElseTheShops() {
    java.time.LocalDate day = java.time.LocalDate.of(2026, 1, 5);
    AwayStretches.Rule shop = PresenceEventService.rule(settings, employee, day);
    assertEquals(10, shop.awayAfterMinutes());
    assertTrue(shop.workHoursOnly());
    assertEquals(java.time.LocalTime.of(9, 0), shop.workStart());
    assertEquals(java.time.LocalTime.of(21, 0), shop.workEnd());
    employee.setWorkStart("12:00");
    employee.setWorkEnd("20:00");
    assertEquals(java.time.LocalTime.of(12, 0),
        PresenceEventService.rule(settings, employee, day).workStart());
  }
}
