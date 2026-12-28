package com.inventory.hr.validation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.rest.dto.request.UpdateHrSettingsRequest;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class HrSettingsValidatorTest {

  private final HrSettingsValidator validator = new HrSettingsValidator();

  private static UpdateHrSettingsRequest withWeeklyOff(String from, List<DayOfWeek> days) {
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    UpdateHrSettingsRequest.WeeklyOffChange c = new UpdateHrSettingsRequest.WeeklyOffChange();
    c.setEffectiveFrom(from);
    c.setDays(days);
    r.setWeeklyOff(c);
    return r;
  }

  @Test
  void anEmptyRequestIsValid() {
    assertDoesNotThrow(() -> validator.validate(new UpdateHrSettingsRequest()));
  }

  private static UpdateHrSettingsRequest capture(Double lat, Double lng, Integer radius) {
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    UpdateHrSettingsRequest.AttendanceCaptureChange c =
        new UpdateHrSettingsRequest.AttendanceCaptureChange();
    c.setShopLat(lat);
    c.setShopLng(lng);
    c.setRadiusMetres(radius);
    r.setAttendanceCapture(c);
    return r;
  }

  @Test
  void shopCoordinatesMustBeOnEarth() {
    assertDoesNotThrow(() -> validator.validate(capture(-90.0, 180.0, null)));
    assertDoesNotThrow(() -> validator.validate(capture(90.0, -180.0, null)));
    assertThrows(ValidationException.class, () -> validator.validate(capture(90.01, 0.0, null)));
    assertThrows(ValidationException.class, () -> validator.validate(capture(-91.0, 0.0, null)));
    assertThrows(ValidationException.class, () -> validator.validate(capture(0.0, 180.5, null)));
    assertThrows(ValidationException.class,
        () -> validator.validate(capture(0.0, -181.0, null)));
    assertThrows(ValidationException.class,
        () -> validator.validate(capture(Double.NaN, 0.0, null)));
  }

  @Test
  void theRadiusIsThirtyToOneThousandMetres() {
    assertDoesNotThrow(() -> validator.validate(capture(null, null, 30)));
    assertDoesNotThrow(() -> validator.validate(capture(null, null, 1_000)));
    assertThrows(ValidationException.class, () -> validator.validate(capture(null, null, 29)));
    assertThrows(ValidationException.class,
        () -> validator.validate(capture(null, null, 1_001)));
  }

  @Test
  void theLocationCheckNeedsTheShopLocation() {
    HrSettings.AttendanceCapture merged = new HrSettings.AttendanceCapture();
    merged.setLocationCheck(true);
    merged.setShopLat(12.97);
    assertThrows(ValidationException.class, () -> validator.validateAttendanceCapture(merged));

    merged.setShopLng(77.59);
    assertDoesNotThrow(() -> validator.validateAttendanceCapture(merged));

    HrSettings.AttendanceCapture off = new HrSettings.AttendanceCapture();
    off.setLocationCheck(false);
    assertDoesNotThrow(() -> validator.validateAttendanceCapture(off));
  }

  @Test
  void weeklyOffNeedsAMonthAndAtLeastOneWorkingDay() {
    assertThrows(ValidationException.class,
        () -> validator.validate(withWeeklyOff("2025-13", List.of(DayOfWeek.SUNDAY))));
    assertThrows(ValidationException.class,
        () -> validator.validate(withWeeklyOff("2025-04", Arrays.asList(DayOfWeek.values()))));
    assertThrows(ValidationException.class,
        () -> validator.validate(withWeeklyOff("2025-04",
            List.of(DayOfWeek.SUNDAY, DayOfWeek.SUNDAY))));
    assertThrows(ValidationException.class,
        () -> validator.validate(withWeeklyOff("2025-04", List.of())));
    assertDoesNotThrow(() -> validator.validate(withWeeklyOff("2025-04",
        List.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))));
  }

  @Test
  void timesAndRangesAreChecked() {
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    r.setWorkStart("24:00");
    assertThrows(ValidationException.class, () -> validator.validate(r));

    UpdateHrSettingsRequest grace = new UpdateHrSettingsRequest();
    grace.setGraceMinutes(-1);
    assertThrows(ValidationException.class, () -> validator.validate(grace));

    UpdateHrSettingsRequest half = new UpdateHrSettingsRequest();
    half.setHalfDayBelowHours(BigDecimal.ZERO);
    assertThrows(ValidationException.class, () -> validator.validate(half));

    UpdateHrSettingsRequest multiplier = new UpdateHrSettingsRequest();
    multiplier.setOvertimeMultiplier(new BigDecimal("0.9"));
    assertThrows(ValidationException.class, () -> validator.validate(multiplier));
  }

  @Test
  void workStartMustBeBeforeWorkEnd() {
    assertThrows(ValidationException.class, () -> validator.validateHours("21:00", "09:00"));
    assertThrows(ValidationException.class, () -> validator.validateHours("09:00", "09:00"));
    assertDoesNotThrow(() -> validator.validateHours("09:00", "21:00"));
  }

  @Test
  void theSalaryMonthStartsOnADayFrom1To28() {
    for (int day : new int[] {0, 29, 31, -1}) {
      UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
      r.setPayCycleStartDay(day);
      assertThrows(ValidationException.class, () -> validator.validate(r), "day " + day);
    }
    for (int day : new int[] {1, 26, 28}) {
      UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
      r.setPayCycleStartDay(day);
      assertDoesNotThrow(() -> validator.validate(r), "day " + day);
    }
  }

  @Test
  void theReminderIsZeroToSevenDaysAndTheReviewOneToTen() {
    for (int ok : new int[] {0, 2, 7}) {
      UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
      r.setLockReminderDays(ok);
      assertDoesNotThrow(() -> validator.validate(r));
    }
    for (int bad : new int[] {-1, 8}) {
      UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
      r.setLockReminderDays(bad);
      assertThrows(ValidationException.class, () -> validator.validate(r));
    }
    for (int ok : new int[] {1, 3, 10}) {
      UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
      r.setReviewDays(ok);
      assertDoesNotThrow(() -> validator.validate(r));
    }
    for (int bad : new int[] {0, 11}) {
      UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
      r.setReviewDays(bad);
      assertThrows(ValidationException.class, () -> validator.validate(r));
    }
  }

  @Test
  void theSalaryStructureFollowsTheSameRules() {
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    r.setSalaryStructure(new com.inventory.hr.domain.model.SalaryStructure(true, 50, 40,
        new java.util.ArrayList<>()));
    assertDoesNotThrow(() -> validator.validate(r));
    r.getSalaryStructure().setBasicPercent(0);
    assertThrows(ValidationException.class, () -> validator.validate(r));
  }

  @Test
  void professionalTaxNeedsAState() {
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    r.setStatutory(new com.inventory.hr.domain.model.StatutorySettings(true, true, true, null));
    ValidationException e = assertThrows(ValidationException.class, () -> validator.validate(r));
    assertEquals("Choose the state for professional tax", e.getMessage());
    r.getStatutory().setPtState(
        com.inventory.hr.domain.model.enums.ProfessionalTaxState.KARNATAKA);
    assertDoesNotThrow(() -> validator.validate(r));
    r.setStatutory(new com.inventory.hr.domain.model.StatutorySettings(true, false, false, null));
    assertDoesNotThrow(() -> validator.validate(r));
  }

  private static UpdateHrSettingsRequest breakTime(String start, Integer minutes, Integer buffer) {
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    UpdateHrSettingsRequest.BreakChange b = new UpdateHrSettingsRequest.BreakChange();
    b.setBreakStart(start);
    b.setBreakMinutes(minutes);
    b.setBreakBufferMinutes(buffer);
    r.setBreakTime(b);
    return r;
  }

  @Test
  void aBreakNeedsAStartAndALengthInRange() {
    assertDoesNotThrow(() -> validator.validate(breakTime("13:00", 45, 10)));
    assertDoesNotThrow(() -> validator.validate(breakTime("13:00", 5, null)));
    assertDoesNotThrow(() -> validator.validate(breakTime(null, null, null)), "no break");
    assertThrows(ValidationException.class, () -> validator.validate(breakTime("13:00", 4, 0)));
    assertThrows(ValidationException.class, () -> validator.validate(breakTime("13:00", 181, 0)));
    assertThrows(ValidationException.class, () -> validator.validate(breakTime("13:00", null, 0)));
    assertThrows(ValidationException.class, () -> validator.validate(breakTime(null, 45, null)));
    assertThrows(ValidationException.class, () -> validator.validate(breakTime("1pm", 45, 0)));
  }

  @Test
  void theBreakBufferIsZeroToSixtyAndOnlyWithABreak() {
    assertDoesNotThrow(() -> validator.validate(breakTime("13:00", 45, 0)));
    assertDoesNotThrow(() -> validator.validate(breakTime("13:00", 45, 60)));
    assertThrows(ValidationException.class, () -> validator.validate(breakTime("13:00", 45, 61)));
    assertThrows(ValidationException.class, () -> validator.validate(breakTime("13:00", 45, -1)));
    assertThrows(ValidationException.class, () -> validator.validate(breakTime(null, null, 10)));
  }

  @Test
  void theBreakMustEndBeforeMidnight() {
    assertThrows(ValidationException.class, () -> validator.validate(breakTime("23:30", 30, 0)));
    assertDoesNotThrow(() -> validator.validate(breakTime("22:00", 60, 0)));
  }
}
