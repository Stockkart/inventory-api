package com.inventory.hr.service;

import static com.inventory.hr.HrTestFixtures.SHOP;
import static com.inventory.hr.HrTestFixtures.USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.DevicePairing;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrAuditAction;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.OutsideAction;
import com.inventory.hr.domain.model.enums.PairingStatus;
import com.inventory.hr.domain.model.enums.PerDayBasis;
import com.inventory.hr.domain.repository.AttendanceDayRepository;
import com.inventory.hr.domain.repository.DevicePairingRepository;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.hr.domain.repository.HrSettingsRepository;
import com.inventory.hr.mapper.HrSettingsMapper;
import com.inventory.hr.mapper.HrSettingsMapperImpl;
import com.inventory.hr.rest.dto.request.UpdateHrSettingsRequest;
import com.inventory.hr.rest.dto.response.HrSettingsResponse;
import com.inventory.hr.service.HrAuditService.AuditEntry;
import com.inventory.hr.validation.HrSettingsValidator;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

@ExtendWith(MockitoExtension.class)
class HrSettingsServiceTest {

  @Mock private HrSettingsRepository settingsRepository;
  @Mock private EmployeeRepository employeeRepository;
  @Mock private AttendanceDayRepository attendanceDayRepository;
  @Mock private DevicePairingRepository pairingRepository;
  @Spy private HrSettingsValidator validator = new HrSettingsValidator();
  @Spy private HrSettingsMapper mapper = new HrSettingsMapperImpl();
  @Mock private HrPermissionGuard guard;
  @Mock private PeriodLockService periodLockService;
  @Mock private HrAuditService auditService;
  @Mock private org.springframework.data.mongodb.core.MongoTemplate mongoTemplate;
  @Mock private com.inventory.documentservice.api.port.ShopPrintBranding shopPrintBranding;
  @InjectMocks private HrSettingsService service;

  private static UpdateHrSettingsRequest.WeeklyOffChange weeklyOff(String from, DayOfWeek... days) {
    UpdateHrSettingsRequest.WeeklyOffChange change = new UpdateHrSettingsRequest.WeeklyOffChange();
    change.setEffectiveFrom(from);
    change.setDays(List.of(days));
    return change;
  }

  @Test
  void defaultsAreServedWithoutWritingAnything() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());

    HrSettingsResponse response = service.get(USER, SHOP);

    assertFalse(response.isSaved());
    assertEquals("09:00", response.getWorkStart());
    assertEquals("21:00", response.getWorkEnd());
    assertEquals(15, response.getGraceMinutes());
    assertEquals(new BigDecimal("4"), response.getHalfDayBelowHours());
    assertEquals(false, response.getOvertimeEnabled());
    assertEquals(new BigDecimal("1.5"), response.getOvertimeMultiplier());
    assertEquals(PerDayBasis.CALENDAR_DAYS, response.getPerDayBasis());
    assertEquals(List.of(DayOfWeek.SUNDAY), response.getCurrentWeeklyOffDays());
    assertNull(response.getRevision());
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void pfEsiAndProfessionalTaxAreOffUntilSwitchedOn() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());

    HrSettingsResponse response = service.get(USER, SHOP);

    assertEquals(false, response.getStatutory().getPfEnabled());
    assertEquals(false, response.getStatutory().getEsiEnabled());
    assertEquals(false, response.getStatutory().getPtEnabled());
    assertNull(response.getStatutory().getPtState());
  }

  @Test
  void savedSwitchesAreReturnedWithMissingOnesFilledInAsOff() {
    HrSettings stored = new HrSettings();
    stored.setShopId(SHOP);
    stored.setStatutory(new com.inventory.hr.domain.model.StatutorySettings(true, null, true,
        com.inventory.hr.domain.model.enums.ProfessionalTaxState.MAHARASHTRA));
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));

    HrSettingsResponse response = service.get(USER, SHOP);

    assertEquals(true, response.getStatutory().getPfEnabled());
    assertEquals(false, response.getStatutory().getEsiEnabled());
    assertEquals(com.inventory.hr.domain.model.enums.ProfessionalTaxState.MAHARASHTRA,
        response.getStatutory().getPtState());
  }

  @Test
  void attendanceCaptureDefaultsToEverythingOff() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());

    HrSettingsResponse.AttendanceCaptureDto c = service.get(USER, SHOP).getAttendanceCapture();

    assertFalse(c.isSelfCheckIn());
    assertFalse(c.isBiometricApp(), "off for every shop until saved (R1.1)");
    assertFalse(c.isLocationCheck());
    assertNull(c.getShopLat());
    assertNull(c.getShopLng());
    assertEquals(100, c.getRadiusMetres());
    assertEquals(OutsideAction.BLOCK, c.getOutsideAction());
  }

  @Test
  void theBiometricAppSwitchTurnsOnAndOffWithoutTouchingTheOtherCaptureSettings() {
    HrSettings stored = new HrSettings();
    stored.setRevision(1L);
    stored.setAttendanceCapture(new HrSettings.AttendanceCapture(true, null, true, 12.97, 77.59,
        250, OutsideAction.FLAG));
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));

    HrSettingsResponse.AttendanceCaptureDto on =
        service.update(USER, SHOP, biometricApp(1L, true)).getAttendanceCapture();

    assertTrue(on.isBiometricApp());
    assertFalse(on.isSelfCheckIn(), "browser check-in is removed (hr-improvements R4)");
    assertTrue(on.isLocationCheck(), "unchanged (R1.2)");
    assertEquals(12.97, on.getShopLat());
    assertEquals(250, on.getRadiusMetres());
    assertEquals(OutsideAction.FLAG, on.getOutsideAction());

    HrSettingsResponse.AttendanceCaptureDto off =
        service.update(USER, SHOP, biometricApp(1L, false)).getAttendanceCapture();

    assertFalse(off.isBiometricApp());
    assertFalse(off.isSelfCheckIn());
    assertTrue(off.isLocationCheck());
    // turning the switch off deletes nothing: pairings are only ever read here (R1.5)
    verify(pairingRepository, never()).save(any());
    verify(pairingRepository, never()).delete(any());
    verify(pairingRepository, never()).deleteAll(any());
  }

  @Test
  void theBiometricAppSwitchDoesNotNeedTheSelfCheckInOrTheLocationCheck() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));

    HrSettingsResponse.AttendanceCaptureDto c =
        service.update(USER, SHOP, biometricApp(null, true)).getAttendanceCapture();

    assertTrue(c.isBiometricApp());
    assertFalse(c.isSelfCheckIn());
    assertFalse(c.isLocationCheck());
  }

  @Test
  void aBiometricAppSwitchChangeIsAuditedWithTheOldAndNewValue() {
    HrSettings stored = new HrSettings();
    stored.setId("settings-1");
    stored.setRevision(2L);
    stored.setAttendanceCapture(new HrSettings.AttendanceCapture(false, false, false, null, null,
        null, null));
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));

    service.update(USER, SHOP, biometricApp(2L, true));

    ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(entry.capture());
    assertEquals(HrAuditAction.SETTINGS_CHANGED, entry.getValue().action());
    assertEquals(USER, entry.getValue().actorUserId());
    assertEquals(false, entry.getValue().before().get("biometricApp"));
    assertEquals(true, entry.getValue().after().get("biometricApp"));
  }

  @Test
  void aUserWithoutManageSettingsCannotFlipTheBiometricAppSwitch() {
    doThrow(new BaseException(ErrorCode.ACCESS_DENIED, "no"))
        .when(guard).require(USER, SHOP, HrPermission.MANAGE_SETTINGS);

    BaseException e = assertThrows(BaseException.class,
        () -> service.update(USER, SHOP, biometricApp(null, true)));

    assertEquals(ErrorCode.ACCESS_DENIED, e.getErrorCode());
    verify(settingsRepository, never()).save(any());
    verify(auditService, never()).record(any());
  }

  @Test
  void thePairedEmployeeCountCountsActivePairingsOfEmployeesWhoHaveNotExited() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(pairingRepository.findByShopIdAndStatus(SHOP, PairingStatus.ACTIVE)).thenReturn(List.of(
        pairing("emp-a"), pairing("emp-b"), pairing("emp-exited")));
    when(employeeRepository.countByShopIdAndIdInAndStatus(SHOP,
        new LinkedHashSet<>(List.of("emp-a", "emp-b", "emp-exited")), EmployeeStatus.ACTIVE))
        .thenReturn(2L);

    assertEquals(2L, service.get(USER, SHOP).getPairedEmployeeCount());
  }

  @Test
  void thePairedEmployeeCountIsZeroWithoutAnyPairingAndSkipsTheEmployeeRead() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());

    assertEquals(0L, service.get(USER, SHOP).getPairedEmployeeCount());
    verify(employeeRepository, never()).countByShopIdAndIdInAndStatus(any(), any(), any());
  }

  @Test
  void thePairedEmployeeCountIsReturnedAfterASaveToo() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    when(pairingRepository.findByShopIdAndStatus(SHOP, PairingStatus.ACTIVE))
        .thenReturn(List.of(pairing("emp-a")));
    when(employeeRepository.countByShopIdAndIdInAndStatus(any(), any(), any())).thenReturn(1L);

    assertEquals(1L, service.update(USER, SHOP, biometricApp(null, false)).getPairedEmployeeCount());
  }

  private static UpdateHrSettingsRequest biometricApp(Long revision, boolean on) {
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setRevision(revision);
    UpdateHrSettingsRequest.AttendanceCaptureChange change =
        new UpdateHrSettingsRequest.AttendanceCaptureChange();
    change.setBiometricApp(on);
    request.setAttendanceCapture(change);
    return request;
  }

  private static DevicePairing pairing(String employeeId) {
    DevicePairing p = new DevicePairing();
    p.setId("pairing-" + employeeId);
    p.setShopId(SHOP);
    p.setEmployeeId(employeeId);
    p.setStatus(PairingStatus.ACTIVE);
    return p;
  }

  @Test
  void attendanceCaptureIsAPartialUpdate() {
    HrSettings stored = new HrSettings();
    stored.setRevision(3L);
    stored.setAttendanceCapture(new HrSettings.AttendanceCapture(true, null, false, 12.97, 77.59,
        250, OutsideAction.FLAG));
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setRevision(3L);
    UpdateHrSettingsRequest.AttendanceCaptureChange change =
        new UpdateHrSettingsRequest.AttendanceCaptureChange();
    change.setLocationCheck(true);
    request.setAttendanceCapture(change);

    HrSettingsResponse.AttendanceCaptureDto c =
        service.update(USER, SHOP, request).getAttendanceCapture();

    assertFalse(c.isSelfCheckIn(), "a stored on reads off (hr-improvements R4)");
    assertTrue(c.isLocationCheck(), "changed");
    assertEquals(12.97, c.getShopLat());
    assertEquals(250, c.getRadiusMetres());
    assertEquals(OutsideAction.FLAG, c.getOutsideAction());
  }

  @Test
  void theLocationCheckCannotBeTurnedOnWithoutTheShopLocation() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    UpdateHrSettingsRequest.AttendanceCaptureChange change =
        new UpdateHrSettingsRequest.AttendanceCaptureChange();
    change.setLocationCheck(true);
    request.setAttendanceCapture(change);

    assertThrows(ValidationException.class, () -> service.update(USER, SHOP, request));
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void turningOnBrowserCheckInIsRefused() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    UpdateHrSettingsRequest.AttendanceCaptureChange change =
        new UpdateHrSettingsRequest.AttendanceCaptureChange();
    change.setSelfCheckIn(true);
    request.setAttendanceCapture(change);

    ValidationException e =
        assertThrows(ValidationException.class, () -> service.update(USER, SHOP, request));
    assertEquals(HrSettingsService.SELF_CHECK_IN_REMOVED, e.getMessage());
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void theAuditSaysWhetherTheShopLocationIsSetButNotWhere() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    UpdateHrSettingsRequest.AttendanceCaptureChange change =
        new UpdateHrSettingsRequest.AttendanceCaptureChange();
    change.setShopLat(12.97);
    change.setShopLng(77.59);
    request.setAttendanceCapture(change);

    service.update(USER, SHOP, request);

    ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(entry.capture());
    assertEquals(HrAuditAction.SETTINGS_CHANGED, entry.getValue().action());
    assertEquals(true, entry.getValue().after().get("shopLocationSet"));
    assertFalse(entry.getValue().after().toString().contains("12.97"));
  }

  @Test
  void theResponseCarriesTheCurrentSalaryPeriod() {
    HrSettings stored = new HrSettings();
    stored.setPayCycleStartDay(24);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    try (org.mockito.MockedStatic<com.inventory.hr.utils.HrDateUtils> dates =
        org.mockito.Mockito.mockStatic(com.inventory.hr.utils.HrDateUtils.class,
            org.mockito.Mockito.CALLS_REAL_METHODS)) {
      dates.when(com.inventory.hr.utils.HrDateUtils::today)
          .thenReturn(java.time.LocalDate.of(2026, 10, 26));
      assertEquals("2026-11", service.get(USER, SHOP).getCurrentSalaryPeriod());
    }
  }

  @Test
  void readingNeedsSomeHrPermission() {
    doThrow(new BaseException(ErrorCode.ACCESS_DENIED, "no")).when(guard).requireAny(USER, SHOP);

    assertThrows(BaseException.class, () -> service.get(USER, SHOP));
  }

  @Test
  void savingNeedsManageSettings() {
    doThrow(new BaseException(ErrorCode.ACCESS_DENIED, "no"))
        .when(guard).require(USER, SHOP, HrPermission.MANAGE_SETTINGS);

    assertThrows(BaseException.class,
        () -> service.update(USER, SHOP, new UpdateHrSettingsRequest()));
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void aWeeklyOffChangeAppliesFromItsMonthAndEarlierMonthsKeepTheOldDays() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setWeeklyOff(weeklyOff("2025-04", DayOfWeek.TUESDAY));
    request.setGraceMinutes(10);

    HrSettingsResponse response = service.update(USER, SHOP, request);

    assertTrue(response.isSaved());
    assertEquals(10, response.getGraceMinutes());
    assertEquals(2, response.getWeeklyOffSchedule().size());
    ArgumentCaptor<HrSettings> saved = ArgumentCaptor.forClass(HrSettings.class);
    verify(settingsRepository).save(saved.capture());
    assertEquals(List.of(DayOfWeek.SUNDAY), HrSettingsService.weeklyOffFor(saved.getValue(), "2025-03"));
    assertEquals(List.of(DayOfWeek.TUESDAY), HrSettingsService.weeklyOffFor(saved.getValue(), "2025-04"));
    assertEquals(List.of(DayOfWeek.TUESDAY), HrSettingsService.weeklyOffFor(saved.getValue(), "2026-01"));
    verify(periodLockService).assertOpen(SHOP, "2025-04");
  }

  @Test
  void aNewRuleReplacesRulesStartingOnOrAfterIt() {
    List<HrSettings.WeeklyOffEntry> current = new ArrayList<>(List.of(
        new HrSettings.WeeklyOffEntry("0000-01", List.of(DayOfWeek.SUNDAY)),
        new HrSettings.WeeklyOffEntry("2025-06", List.of(DayOfWeek.MONDAY))));

    List<HrSettings.WeeklyOffEntry> next =
        HrSettingsService.applyWeeklyOff(current, "2025-05", List.of(DayOfWeek.FRIDAY));

    assertEquals(List.of("0000-01", "2025-05"),
        next.stream().map(HrSettings.WeeklyOffEntry::getEffectiveFrom).toList());
  }

  @Test
  void theSalaryMonthStartCannotChangeOnceAnyPayrollIsFinalised() {
    HrSettings stored = new HrSettings();
    stored.setShopId(SHOP);
    stored.setRevision(1L);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(periodLockService.hasLockedRun(SHOP)).thenReturn(true);
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setRevision(1L);
    request.setPayCycleStartDay(26);

    BaseException e = assertThrows(BaseException.class, () -> service.update(USER, SHOP, request));

    assertEquals(ErrorCode.HR_RUN_STATE_CONFLICT, e.getErrorCode());
    assertEquals("The salary month start can be changed only before any payroll is finalised.",
        e.getMessage());
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void theSalaryMonthStartChangesWhileOnlyDraftsExistAndDefaultsToOne() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    assertEquals(1, service.get(USER, SHOP).getPayCycleStartDay());
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setPayCycleStartDay(26);

    HrSettingsResponse response = service.update(USER, SHOP, request);

    assertEquals(26, response.getPayCycleStartDay());
    verify(periodLockService).hasLockedRun(SHOP);
  }

  @Test
  void sendingTheSameStartDayDoesNotNeedTheRunCheck() {
    HrSettings stored = new HrSettings();
    stored.setShopId(SHOP);
    stored.setRevision(1L);
    stored.setPayCycleStartDay(26);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setRevision(1L);
    request.setPayCycleStartDay(26);

    assertEquals(26, service.update(USER, SHOP, request).getPayCycleStartDay());
    verify(periodLockService, never()).hasLockedRun(SHOP);
  }

  @Test
  void aStaleRevisionIsAConflict() {
    HrSettings stored = new HrSettings();
    stored.setShopId(SHOP);
    stored.setRevision(3L);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setRevision(2L);

    BaseException e = assertThrows(BaseException.class, () -> service.update(USER, SHOP, request));
    assertEquals(ErrorCode.HR_CONCURRENT_UPDATE, e.getErrorCode());
  }

  @Test
  void onceSavedAnUpdateMustSayWhichRevisionItEdits() {
    HrSettings stored = new HrSettings();
    stored.setShopId(SHOP);
    stored.setRevision(0L);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));

    assertThrows(ValidationException.class,
        () -> service.update(USER, SHOP, new UpdateHrSettingsRequest()));
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void aLostUpdateAtSaveIsAConflict() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(settingsRepository.save(any(HrSettings.class)))
        .thenThrow(new OptimisticLockingFailureException("version"));

    BaseException e = assertThrows(BaseException.class,
        () -> service.update(USER, SHOP, new UpdateHrSettingsRequest()));
    assertEquals(ErrorCode.HR_CONCURRENT_UPDATE, e.getErrorCode());
  }

  @Test
  void hoursAreCheckedAfterMergingWithTheStoredRow() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setWorkStart("22:00"); // after the default end 21:00

    assertThrows(ValidationException.class, () -> service.update(USER, SHOP, request));
  }

  @Test
  void aSaveIsAuditedAsSettingsChanged() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setOvertimeEnabled(true);

    service.update(USER, SHOP, request);

    ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(entry.capture());
    assertEquals(HrAuditAction.SETTINGS_CHANGED, entry.getValue().action());
    assertNull(entry.getValue().before());
    assertEquals(true, entry.getValue().after().get("overtimeEnabled"));
  }

  @Test
  void setupStatusReportsWhatExists() {
    when(settingsRepository.existsByShopId(SHOP)).thenReturn(true);
    when(employeeRepository.countByShopIdAndStatus(SHOP, EmployeeStatus.ACTIVE)).thenReturn(4L);
    when(attendanceDayRepository.existsByShopId(SHOP)).thenReturn(false);

    var status = service.setupStatus(USER, SHOP);

    assertTrue(status.isSettingsSaved());
    assertEquals(4L, status.getEmployeeCount());
    assertFalse(status.isAttendanceMarked());
  }

  private static UpdateHrSettingsRequest breakTime(Long revision, String start, Integer minutes,
      Integer buffer) {
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    r.setRevision(revision);
    UpdateHrSettingsRequest.BreakChange b = new UpdateHrSettingsRequest.BreakChange();
    b.setBreakStart(start);
    b.setBreakMinutes(minutes);
    b.setBreakBufferMinutes(buffer);
    r.setBreakTime(b);
    return r;
  }

  @Test
  void theBreakIsSetAsAWholeAndAnEmptyBreakTurnsItOff() {
    HrSettings stored = new HrSettings();
    stored.setRevision(1L);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));

    HrSettingsResponse on = service.update(USER, SHOP, breakTime(1L, "13:00", 45, 10));

    assertEquals("13:00", on.getBreakStart());
    assertEquals(45, on.getBreakMinutes());
    assertEquals(10, on.getBreakBufferMinutes());

    HrSettingsResponse off = service.update(USER, SHOP, breakTime(1L, null, null, null));

    assertNull(off.getBreakStart());
    assertNull(off.getBreakMinutes());
    assertNull(off.getBreakBufferMinutes(), "nothing of the old break is left behind");
    assertNull(stored.getBreakMinutes());
    assertNull(stored.getBreakBufferMinutes());
  }

  @Test
  void aSaveWithoutABreakKeepsTheStoredOne() {
    HrSettings stored = new HrSettings();
    stored.setRevision(1L);
    stored.setBreakStart("13:00");
    stored.setBreakMinutes(45);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    UpdateHrSettingsRequest grace = new UpdateHrSettingsRequest();
    grace.setRevision(1L);
    grace.setGraceMinutes(10);

    HrSettingsResponse r = service.update(USER, SHOP, grace);

    assertEquals("13:00", r.getBreakStart());
    assertEquals(45, r.getBreakMinutes());
    assertEquals(0, r.getBreakBufferMinutes(), "a break without a buffer has buffer 0");
  }

  @Test
  void noBreakUnlessStartAndLengthAreBothStored() {
    HrSettings half = new HrSettings();
    half.setBreakStart("13:00");

    HrSettings effective = HrSettingsService.withDefaults(half, SHOP);

    assertNull(effective.getBreakStart());
    assertNull(effective.getBreakMinutes());
    assertNull(effective.getBreakBufferMinutes());
    assertNull(HrSettingsService.withDefaults(null, SHOP).getBreakStart());
  }

  // ---- Away alerts (away-alerts L2.1) ----------------------------------------------------------

  private static UpdateHrSettingsRequest awayAlerts(Long revision, Boolean enabled,
      Integer minutes, Boolean approvers, Boolean worker, Boolean hours) {
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    r.setRevision(revision);
    UpdateHrSettingsRequest.AttendanceCaptureChange c =
        new UpdateHrSettingsRequest.AttendanceCaptureChange();
    UpdateHrSettingsRequest.AwayAlertsChange a = new UpdateHrSettingsRequest.AwayAlertsChange();
    a.setEnabled(enabled);
    a.setAwayAfterMinutes(minutes);
    a.setNotifyApprovers(approvers);
    a.setNotifyWorker(worker);
    a.setWorkHoursOnly(hours);
    c.setAwayAlerts(a);
    r.setAttendanceCapture(c);
    return r;
  }

  private static HrSettings readyForAwayAlerts() {
    HrSettings stored = new HrSettings();
    stored.setRevision(1L);
    stored.setAttendanceCapture(new HrSettings.AttendanceCapture(false, true, true, 12.97, 77.59,
        100, OutsideAction.BLOCK));
    return stored;
  }

  @Test
  void awayAlertsAreOffWithTheirDefaultsUntilSaved() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    HrSettingsResponse.AwayAlertsDto a = service.get(USER, SHOP).getAttendanceCapture()
        .getAwayAlerts();
    assertFalse(a.isEnabled());
    assertEquals(10, a.getAwayAfterMinutes());
    assertTrue(a.isNotifyApprovers());
    assertTrue(a.isNotifyWorker());
    assertTrue(a.isWorkHoursOnly());
  }

  @Test
  void awayAlertsAreSetAsAWholeWithNullsAsDefaults() {
    HrSettings stored = readyForAwayAlerts();
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));

    HrSettingsResponse.AwayAlertsDto on = service.update(USER, SHOP,
        awayAlerts(1L, true, 25, false, null, false)).getAttendanceCapture().getAwayAlerts();
    assertTrue(on.isEnabled());
    assertEquals(25, on.getAwayAfterMinutes());
    assertFalse(on.isNotifyApprovers());
    assertTrue(on.isNotifyWorker(), "a null field is its default");
    assertFalse(on.isWorkHoursOnly());

    // the whole object is replaced: what is left out goes back to its default
    HrSettingsResponse.AwayAlertsDto again = service.update(USER, SHOP,
        awayAlerts(1L, true, null, null, null, null)).getAttendanceCapture().getAwayAlerts();
    assertEquals(10, again.getAwayAfterMinutes());
    assertTrue(again.isNotifyApprovers());
    assertTrue(again.isWorkHoursOnly());
    // and the rest of the capture settings are kept
    assertTrue(stored.getAttendanceCapture().getLocationCheck());
  }

  @Test
  void aSaveWithoutAwayAlertsKeepsThemAndTurningTheLocationCheckOffIsNotRefused() {
    HrSettings stored = readyForAwayAlerts();
    stored.getAttendanceCapture().setAwayAlerts(new HrSettings.AwayAlerts(true, 15, true, true,
        true));
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    r.setRevision(1L);
    UpdateHrSettingsRequest.AttendanceCaptureChange c =
        new UpdateHrSettingsRequest.AttendanceCaptureChange();
    c.setLocationCheck(false);
    r.setAttendanceCapture(c);

    HrSettingsResponse.AttendanceCaptureDto dto =
        service.update(USER, SHOP, r).getAttendanceCapture();

    assertEquals(15, dto.getAwayAlerts().getAwayAfterMinutes());
    assertTrue(dto.getAwayAlerts().isEnabled(), "kept as saved");
    assertFalse(HrSettingsService.awayAlertsActive(stored.getAttendanceCapture()),
        "but not in force without the location check");
  }

  @Test
  void turningAwayAlertsOnNamesWhatIsMissing() {
    HrSettings stored = new HrSettings();
    stored.setRevision(1L);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));

    ValidationException e = assertThrows(ValidationException.class,
        () -> service.update(USER, SHOP, awayAlerts(1L, true, 10, null, null, null)));
    assertEquals("To turn on Away alerts, first turn on the location check, set the shop "
        + "location and turn on the Attendance app", e.getMessage());
    verify(settingsRepository, never()).save(any());

    stored.setAttendanceCapture(new HrSettings.AttendanceCapture(false, false, true, 12.97, 77.59,
        100, OutsideAction.BLOCK));
    e = assertThrows(ValidationException.class,
        () -> service.update(USER, SHOP, awayAlerts(1L, true, 10, null, null, null)));
    assertEquals("To turn on Away alerts, first turn on the Attendance app", e.getMessage());
  }

  @Test
  void awayAlertsCanBeSwitchedOffWhateverIsMissing() {
    HrSettings stored = new HrSettings();
    stored.setRevision(1L);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    assertFalse(service.update(USER, SHOP, awayAlerts(1L, false, 30, null, null, null))
        .getAttendanceCapture().getAwayAlerts().isEnabled());
  }

  @Test
  void theAwayTimeMustBeFiveToOneHundredTwentyMinutes() {
    for (int bad : new int[] {4, 121, 0, -1}) {
      assertThrows(ValidationException.class,
          () -> validator.validate(awayAlerts(1L, true, bad, null, null, null)));
    }
    validator.validate(awayAlerts(1L, true, 5, null, null, null));
    validator.validate(awayAlerts(1L, true, 120, null, null, null));
  }

  @Test
  void awayAlertsAreInForceOnlyWithEverythingTheyNeed() {
    HrSettings.AttendanceCapture c = new HrSettings.AttendanceCapture(false, true, true, 12.97,
        77.59, 100, OutsideAction.BLOCK);
    assertFalse(HrSettingsService.awayAlertsActive(c), "never switched on");
    c.setAwayAlerts(new HrSettings.AwayAlerts(true, null, null, null, null));
    assertTrue(HrSettingsService.awayAlertsActive(c));
    c.setShopLng(null);
    assertFalse(HrSettingsService.awayAlertsActive(c));
    assertFalse(HrSettingsService.awayAlertsActive(null));
  }

  // ---- shifts (employee-shifts S1) -----------------------------------------------------------

  private static HrSettings withShifts(HrSettings.Shift... shifts) {
    HrSettings stored = new HrSettings();
    stored.setId("s-1");
    stored.setShopId(SHOP);
    stored.setRevision(1L);
    stored.setShifts(new ArrayList<>(List.of(shifts)));
    return stored;
  }

  private static UpdateHrSettingsRequest shifts(HrSettings.Shift... shifts) {
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    r.setRevision(1L);
    r.setShifts(new ArrayList<>(List.of(shifts)));
    return r;
  }

  private static com.inventory.hr.domain.model.Employee onShift(String shiftId, String from) {
    com.inventory.hr.domain.model.Employee e = new com.inventory.hr.domain.model.Employee();
    e.setShiftChanges(new ArrayList<>(List.of(new com.inventory.hr.domain.model.Employee
        .ShiftChange(from, shiftId, java.time.Instant.EPOCH, USER))));
    return e;
  }

  private static final HrSettings.Shift MORNING =
      new HrSettings.Shift("m", "Morning", "07:00", "15:00", null, null, null, null);

  @Test
  void aShiftKeepsItsIdWhenEditedAndANewOneGetsAnId() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(withShifts(MORNING)));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    when(mongoTemplate.find(any(org.springframework.data.mongodb.core.query.Query.class),
        org.mockito.ArgumentMatchers.eq(com.inventory.hr.domain.model.Employee.class)))
        .thenReturn(List.of(onShift("m", "2020-01-01"), onShift("m", "2020-01-01")));

    HrSettingsResponse r = service.update(USER, SHOP, shifts(
        new HrSettings.Shift("m", " Early ", "06:00", "14:00", null, null, null, 10),
        new HrSettings.Shift(null, "Evening", "15:00", "23:00", null, null, null, null)));

    assertEquals(2, r.getShifts().size());
    assertEquals("m", r.getShifts().get(0).getId());
    assertEquals("Early", r.getShifts().get(0).getName());
    assertEquals(10, r.getShifts().get(0).getGraceMinutes());
    assertEquals(2, r.getShifts().get(0).getActiveEmployees(), "on it today (S1.4)");
    assertTrue(r.getShifts().get(1).getId() != null && !r.getShifts().get(1).getId().isBlank());
    assertEquals(0, r.getShifts().get(1).getActiveEmployees());
  }

  @Test
  void removingAShiftSomeoneIsOnTodayOrLaterIsRefused() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(withShifts(MORNING)));
    when(mongoTemplate.find(any(org.springframework.data.mongodb.core.query.Query.class),
        org.mockito.ArgumentMatchers.eq(com.inventory.hr.domain.model.Employee.class)))
        .thenReturn(List.of(onShift("m", "2020-01-01"), onShift("m", "2999-01-01"),
            onShift(null, "2020-01-01")));

    BaseException e = assertThrows(BaseException.class,
        () -> service.update(USER, SHOP, shifts()));

    assertEquals(ErrorCode.HR_SHIFT_IN_USE, e.getErrorCode());
    assertEquals("2 employees are on Morning. Move them first.", e.getMessage());
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void aShiftOnlyInPastEntriesMayBeRemoved() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(withShifts(MORNING)));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    com.inventory.hr.domain.model.Employee moved = onShift("m", "2020-01-01");
    moved.getShiftChanges().add(new com.inventory.hr.domain.model.Employee.ShiftChange(
        "2020-02-01", null, java.time.Instant.EPOCH, USER));
    when(mongoTemplate.find(any(org.springframework.data.mongodb.core.query.Query.class),
        org.mockito.ArgumentMatchers.eq(com.inventory.hr.domain.model.Employee.class)))
        .thenReturn(List.of(moved));

    HrSettingsResponse r = service.update(USER, SHOP, shifts());

    assertTrue(r.getShifts().isEmpty());
  }

  @Test
  void anUnknownShiftIdIsRefused() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(withShifts(MORNING)));

    assertThrows(ValidationException.class, () -> service.update(USER, SHOP, shifts(
        new HrSettings.Shift("other", "Late", "10:00", "18:00", null, null, null, null))));
  }

  @Test
  void aShiftLongerThanSixteenHoursIsRefusedOnSave() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(withShifts()));

    // 20:00 to 14:00 the next day is 18 hours (employee-shifts S1.1, D9)
    assertThrows(ValidationException.class, () -> service.update(USER, SHOP, shifts(
        new HrSettings.Shift(null, "Night", "20:00", "14:00", null, null, null, null))));
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void aShopWithoutShiftsReadsNoEmployees() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());

    assertTrue(service.get(USER, SHOP).getShifts().isEmpty());
    org.mockito.Mockito.verifyNoInteractions(mongoTemplate);
  }

  // ---- payslip template (payslip-template T1, T2.1) ---------------------------------------------

  @Test
  void aShopThatChangedNothingGetsTodaysPayslipAndNoPictures() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());

    HrSettingsResponse response = service.get(USER, SHOP);

    assertEquals(com.inventory.hr.domain.model.enums.PayslipLayout.STANDARD,
        response.getPayslip().getLayout());
    assertEquals("Payslip", response.getPayslip().getTitle());
    assertFalse(response.getPayslip().getShowLogo());
    assertFalse(response.getPayslip().getSections().getBankAccount());
    assertFalse(response.getPayslipPictures().isLogo());
    assertFalse(response.getPayslipPictures().isSignature());
  }

  @Test
  void theSettingsSayWhichBillPicturesExist() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(shopPrintBranding.pictures(SHOP))
        .thenReturn(new com.inventory.documentservice.api.port.ShopPrintBranding.Pictures(true,
            false));

    HrSettingsResponse.PayslipPicturesDto pictures = service.get(USER, SHOP).getPayslipPictures();

    assertTrue(pictures.isLogo());
    assertFalse(pictures.isSignature());
  }

  @Test
  void aPicturesReadFailureStillAnswersTheSettings() {
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    when(shopPrintBranding.pictures(SHOP)).thenThrow(new IllegalStateException("down"));

    assertFalse(service.get(USER, SHOP).getPayslipPictures().isLogo());
  }

  @Test
  void thePayslipTemplateIsSavedTrimmedAndReplacedAsAWhole() {
    HrSettings stored = new HrSettings();
    stored.setRevision(2L);
    com.inventory.hr.domain.model.PayslipTemplate old =
        new com.inventory.hr.domain.model.PayslipTemplate();
    old.setFooterNote("Old note");
    stored.setPayslip(old);
    when(settingsRepository.findByShopId(SHOP)).thenReturn(Optional.of(stored));
    when(settingsRepository.save(any(HrSettings.class))).thenAnswer(i -> i.getArgument(0));
    com.inventory.hr.domain.model.PayslipTemplate sent =
        new com.inventory.hr.domain.model.PayslipTemplate();
    sent.setAccent(com.inventory.hr.domain.model.enums.PayslipAccent.GREEN);
    sent.setTitle("  ");
    sent.setHeaderNote(" Confidential ");
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setRevision(2L);
    request.setPayslip(sent);

    HrSettingsResponse response = service.update(USER, SHOP, request);

    ArgumentCaptor<HrSettings> saved = ArgumentCaptor.forClass(HrSettings.class);
    verify(settingsRepository).save(saved.capture());
    com.inventory.hr.domain.model.PayslipTemplate t = saved.getValue().getPayslip();
    assertEquals(com.inventory.hr.domain.model.enums.PayslipAccent.GREEN, t.getAccent());
    assertNull(t.getTitle(), "blank title = Payslip");
    assertEquals("Confidential", t.getHeaderNote());
    assertNull(t.getFooterNote(), "replaced as a whole");
    assertEquals("Payslip", response.getPayslip().getTitle());
    assertEquals(com.inventory.hr.domain.model.enums.PayslipLayout.STANDARD,
        response.getPayslip().getLayout());
  }

  @Test
  void aTooLongPayslipTextChangesNothing() {
    com.inventory.hr.domain.model.PayslipTemplate sent =
        new com.inventory.hr.domain.model.PayslipTemplate();
    sent.setFooterNote("x".repeat(301));
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setPayslip(sent);

    assertThrows(com.inventory.common.exception.ValidationException.class,
        () -> service.update(USER, SHOP, request));
    verify(settingsRepository, never()).save(any());
  }

  @Test
  void savingThePayslipTemplateNeedsManageSettings() {
    when(guard.require(USER, SHOP, HrPermission.MANAGE_SETTINGS))
        .thenThrow(new BaseException(ErrorCode.ACCESS_DENIED, "no"));
    UpdateHrSettingsRequest request = new UpdateHrSettingsRequest();
    request.setPayslip(new com.inventory.hr.domain.model.PayslipTemplate());

    assertThrows(BaseException.class, () -> service.update(USER, SHOP, request));
    verify(settingsRepository, never()).save(any());
  }
}
