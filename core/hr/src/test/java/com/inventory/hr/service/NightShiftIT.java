package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.DevicePairing;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.PairingStatus;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.PunchRepository;
import com.inventory.hr.rest.dto.request.AppPunchRequest;
import com.inventory.hr.rest.dto.request.ShiftChangeRequest;
import com.inventory.hr.rest.dto.request.UpdateHrSettingsRequest;
import com.inventory.hr.rest.dto.response.AppPunchResponse;
import com.inventory.hr.rest.dto.response.AttendanceRowResponse;
import com.inventory.hr.utils.AppSignatures;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.validation.AppPunchValidator;
import com.inventory.metrics.MetricsWrapper;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Night shifts end to end against a real MongoDB (employee-shifts S6): a 22:00–06:00 shift, a
 * check-in at 22:05 on 12 Mar and a check-out at 06:10 on 13 Mar through the Attendance app's
 * punch path give one day, 12 Mar, with 485 minutes worked, not late, overtime by the shop's
 * rule, and the day is over at the shift's real end (06:00 on 13 Mar), not at midnight. Runs only
 * with {@code -Dstockkart.test.mongo.uri}.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class NightShiftIT {

  private static final String OWNER = "owner-1";
  /** The app sends 24-character lowercase ids. */
  private static final String SHOP = "5f00000000000000000000a1";
  private static final LocalDate D = LocalDate.of(2025, 3, 12);
  private static HrMongoItSupport it;
  private static KeyPair key;

  @BeforeAll
  static void setUp() throws GeneralSecurityException {
    it = new HrMongoItSupport("night_it");
    KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
    g.initialize(new ECGenParameterSpec("secp256r1"));
    key = g.generateKeyPair();
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  /** The Attendance app's punch service over the IT's database, at a pinned clock. */
  private static AppPunchService appPunches(Clock clock) {
    MongoRepositoryFactory repos = new MongoRepositoryFactory(it.template);
    AppRateLimiter rateLimiter = mock(AppRateLimiter.class);
    when(rateLimiter.tryAcquirePunch(anyString())).thenReturn(true);
    AppPunchService service = new AppPunchService();
    ReflectionTestUtils.setField(service, "settingsService", it.settings);
    ReflectionTestUtils.setField(service, "employeeRepository",
        repos.getRepository(EmployeeRepository.class));
    ReflectionTestUtils.setField(service, "selfCheckIn", it.selfCheckIn);
    ReflectionTestUtils.setField(service, "punchDays", it.punchDays);
    ReflectionTestUtils.setField(service, "punchRepository",
        repos.getRepository(PunchRepository.class));
    ReflectionTestUtils.setField(service, "pairingService", it.pairings);
    ReflectionTestUtils.setField(service, "rateLimiter", rateLimiter);
    ReflectionTestUtils.setField(service, "validator", new AppPunchValidator());
    ReflectionTestUtils.setField(service, "consentVersions", new ConsentVersions());
    ReflectionTestUtils.setField(service, "metrics", mock(MetricsWrapper.class));
    service.setClock(clock);
    return service;
  }

  private static Clock at(LocalDate date, int hour, int minute) {
    Instant t = date.atTime(hour, minute).atZone(HrDateUtils.ZONE).toInstant();
    return Clock.fixed(t, ZoneOffset.UTC);
  }

  private static DevicePairing pairing(Employee e) {
    DevicePairing p = new DevicePairing();
    // 24 lowercase hex characters, like the server's ids: one pairing per employee
    p.setId(e.getId());
    p.setShopId(SHOP);
    p.setEmployeeId(e.getId());
    p.setStatus(PairingStatus.ACTIVE);
    p.setPunchPublicKey(Base64.getEncoder().encodeToString(key.getPublic().getEncoded()));
    p.setPhoneModel("Test phone");
    return p;
  }

  /** An online punch now (the server's time decides), signed by the pairing's key. */
  private static AppPunchResponse punch(Employee e, Clock clock)
      throws GeneralSecurityException {
    Instant now = Instant.now(clock).truncatedTo(ChronoUnit.SECONDS);
    AppSignatures.PunchFields f = new AppSignatures.PunchFields(pairing(e).getId(), SHOP,
        e.getId(), UUID.randomUUID().toString().toLowerCase(), now, false, false, null, null, false);
    AppPunchRequest r = new AppPunchRequest();
    r.setPairingId(f.pairingId());
    r.setShopId(f.shopId());
    r.setEmployeeId(f.employeeId());
    r.setPunchId(f.punchId());
    r.setPhoneTime(now.toString());
    r.setOffline(f.offline());
    r.setLocationChecked(f.locationChecked());
    r.setDistanceMetres(f.distanceMetres());
    r.setAccuracyMetres(f.accuracyMetres());
    r.setMock(f.mock());
    Signature s = Signature.getInstance("SHA256withECDSA");
    s.initSign(key.getPrivate());
    s.update(AppSignatures.punchPayload(f));
    r.setSignature(Base64.getEncoder().encodeToString(s.sign()));
    return appPunches(clock).punch(pairing(e), r);
  }

  private static AttendanceRowResponse row(Employee e, LocalDate date) {
    return it.attendance.daily(OWNER, SHOP, HrDateUtils.format(date)).getRows().stream()
        .filter(r -> r.getEmployeeId().equals(e.getId())).findFirst().orElseThrow();
  }

  @Test
  void aNightShiftIsOneDayOnTheDateItStarts() throws GeneralSecurityException {
    UpdateHrSettingsRequest settings = new UpdateHrSettingsRequest();
    settings.setOvertimeEnabled(true);
    UpdateHrSettingsRequest.AttendanceCaptureChange capture =
        new UpdateHrSettingsRequest.AttendanceCaptureChange();
    capture.setBiometricApp(true);
    settings.setAttendanceCapture(capture);
    settings.setShifts(new ArrayList<>(List.of(new HrSettings.Shift(null, "Night", "22:00",
        "06:00", null, null, null, 10))));
    String night = it.settings.update(OWNER, SHOP, settings).getShifts().get(0).getId();
    Employee ravi = it.employee(SHOP, "EMP-N1", "Ravi", null);
    Employee meena = it.employee(SHOP, "EMP-N2", "Meena", null);
    it.employees.changeShifts(OWNER, SHOP,
        new ShiftChangeRequest(List.of(ravi.getId(), meena.getId()), night, "2025-03-01"));

    // check-in 22:05 on 12 Mar
    AppPunchResponse in = punch(ravi, at(D, 22, 5));
    assertEquals(PunchDirection.IN, in.getDirection());
    // 02:00 on 13 Mar: still the 12th's shift, so the next tap is a check-out (S6.7)
    var status = appPunches(at(D.plusDays(1), 2, 0)).status(pairing(ravi));
    assertEquals("2025-03-12", status.getToday());
    assertEquals(PunchDirection.OUT, status.getNextDirection());
    // the app reads the work date with the same cutoff (employee-shifts S6.3)
    assertEquals("14:00", status.getNextMorningBefore());
    // check-out 06:10 on 13 Mar goes to the 12th (S6.2)
    AppPunchResponse out = punch(ravi, at(D.plusDays(1), 6, 10));
    assertEquals(PunchDirection.OUT, out.getDirection());
    assertEquals(485, out.getTodayWorkedMinutes());

    List<Punch> punches = it.template.find(Query.query(Criteria.where("shopId").is(SHOP)
        .and("employeeId").is(ravi.getId())), Punch.class);
    assertEquals(2, punches.size());
    assertTrue(punches.stream().allMatch(p -> "2025-03-12".equals(p.getLocalDate())),
        "both punches belong to the work date");

    AttendanceRowResponse day = row(ravi, D);
    assertEquals("22:05", day.getInTime());
    assertEquals("06:10", day.getOutTime());
    assertEquals("14:00", day.getNextMorningBefore());
    assertEquals(485, day.getWorkedMinutes(), "8 h 05 min across midnight");
    assertFalse(day.isLate(), "22:05 is within 22:00 + 10 min");
    // the shop's rule: overtime on, worked beyond the shift's 480 minutes
    assertEquals(5, day.getOvertimeMinutes());
    assertFalse(day.isMissingCheckOut());
    // nothing on the 13th itself
    AttendanceRowResponse next = row(ravi, D.plusDays(1));
    assertNull(next.getInTime());
    assertNull(next.getWorkedMinutes());

    // Meena checks in at 00:30 on the 13th: the 12th's day, late, and her day is over at the
    // shift's real end (06:00 on the 13th), not at midnight (S6.4)
    punch(meena, at(D.plusDays(1), 0, 30));
    AttendanceRowResponse late = row(meena, D);
    assertEquals("00:30", late.getInTime());
    assertTrue(late.isLate(), "00:30 is two and a half hours after 22:00");
    AttendanceDay stored = it.template.findOne(Query.query(Criteria.where("shopId").is(SHOP)
        .and("employeeId").is(meena.getId()).and("date").is("2025-03-12")), AttendanceDay.class);
    Employee meenaNow = it.template.findById(meena.getId(), Employee.class);
    HrSettings effective = it.settings.effectiveSettings(SHOP);
    assertFalse(PunchDayService.missingCheckOut(stored, meenaNow, effective,
        instant(D.plusDays(1).atTime(5, 59))), "before 06:00 the shift is still on");
    assertTrue(PunchDayService.missingCheckOut(stored, meenaNow, effective,
        instant(D.plusDays(1).atTime(6, 0))), "at the shift's end the check-out is missing");
  }

  private static Instant instant(LocalDateTime local) {
    return local.atZone(HrDateUtils.ZONE).toInstant();
  }
}
