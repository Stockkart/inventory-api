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

  // ---- shifts (employee-shifts S1.1, D9) -----------------------------------------------------

  private static HrSettings.Shift shift(String name, String start, String end) {
    return new HrSettings.Shift(null, name, start, end, null, null, null, null);
  }

  private static HrSettings shopWithBreak() {
    HrSettings s = new HrSettings();
    s.setBreakStart("13:00");
    s.setBreakMinutes(30);
    return s;
  }

  private static String refusal(List<HrSettings.Shift> shifts, HrSettings shop) {
    return assertThrows(ValidationException.class,
        () -> HrSettingsValidator.validateShifts(shifts, shop)).getMessage();
  }

  @Test
  void aShiftMayCrossMidnightAndLastsAtMostSixteenHours() {
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(
        List.of(shift("Morning", "07:00", "15:00")), new HrSettings()));
    // employee-shifts D9, S6.1: an end earlier than the start is the next morning
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(
        List.of(shift("Night", "22:00", "06:00")), new HrSettings()));
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(
        List.of(shift("Long", "16:00", "08:00")), new HrSettings()));
    assertEquals("Longer: hours may be at most 16 hours long",
        refusal(List.of(shift("Longer", "16:00", "08:01")), new HrSettings()));
    assertEquals("Day: hours may be at most 16 hours long",
        refusal(List.of(shift("Day", "05:00", "21:30")), new HrSettings()));
    assertEquals("Same: the end must differ from the start",
        refusal(List.of(shift("Same", "09:00", "09:00")), new HrSettings()));
    refusal(List.of(shift("Bad", "7am", "15:00")), new HrSettings());
  }

  @Test
  void aNightShiftsBreakMayCrossMidnightButMustBeInsideTheShift() {
    HrSettings.Shift night = shift("Night", "22:00", "06:00");
    night.setBreakStart("23:45");
    night.setBreakMinutes(30);
    night.setBreakBufferMinutes(10);
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(List.of(night), new HrSettings()));
    night.setBreakStart("02:00");
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(List.of(night), new HrSettings()));
    night.setBreakStart("05:45");
    assertEquals("Night: the break must be inside the shift",
        refusal(List.of(night), new HrSettings()));
    night.setBreakStart("21:50");
    assertEquals("Night: the break must be inside the shift",
        refusal(List.of(night), new HrSettings()));
    night.setBreakStart("13:00");
    assertEquals("Night: the break must be inside the shift",
        refusal(List.of(night), new HrSettings()));
  }

  @Test
  void shiftNamesAreOneToThirtyCharactersAndUniqueIgnoringCase() {
    assertEquals("There is already a shift called morning", refusal(List.of(
        shift("Morning", "07:00", "15:00"), shift(" morning ", "08:00", "16:00")),
        new HrSettings()));
    refusal(List.of(shift("  ", "07:00", "15:00")), new HrSettings());
    refusal(List.of(shift("x".repeat(31), "07:00", "15:00")), new HrSettings());
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(
        List.of(shift("x".repeat(30), "07:00", "15:00")), new HrSettings()));
  }

  @Test
  void atMostTwentyShifts() {
    List<HrSettings.Shift> many = new java.util.ArrayList<>();
    for (int i = 0; i < 21; i++) {
      many.add(shift("S" + i, "07:00", "15:00"));
    }
    assertEquals("A shop may have at most 20 shifts", refusal(many, new HrSettings()));
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(many.subList(0, 20),
        new HrSettings()));
  }

  @Test
  void aShiftsBreakMustSitInsideItAndUsesTheShopsForBlanks() {
    HrSettings.Shift morning = shift("Morning", "07:00", "15:00");
    morning.setBreakStart("11:00");
    // the length comes from the shop
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(List.of(morning),
        shopWithBreak()));
    assertEquals("Morning: set the break start and length, here or in the shop's hours, before "
        + "a break part", refusal(List.of(morning), new HrSettings()));
    HrSettings.Shift late = shift("Late", "07:00", "15:00");
    late.setBreakStart("14:45");
    assertEquals("Late: the break must be inside the shift", refusal(List.of(late),
        shopWithBreak()));
    HrSettings.Shift early = shift("Early", "07:00", "15:00");
    early.setBreakMinutes(30);
    // starts at the shop's 13:00: inside
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(List.of(early),
        shopWithBreak()));
    HrSettings.Shift tooLong = shift("Long", "07:00", "15:00");
    tooLong.setBreakStart("10:00");
    tooLong.setBreakMinutes(181);
    refusal(List.of(tooLong), shopWithBreak());
    HrSettings.Shift buffer = shift("Buffer", "07:00", "15:00");
    buffer.setBreakStart("10:00");
    buffer.setBreakBufferMinutes(61);
    refusal(List.of(buffer), shopWithBreak());
  }

  @Test
  void aShiftsGraceIsZeroToOneHundredTwenty() {
    HrSettings.Shift s = shift("Morning", "07:00", "15:00");
    s.setGraceMinutes(121);
    refusal(List.of(s), new HrSettings());
    s.setGraceMinutes(120);
    assertDoesNotThrow(() -> HrSettingsValidator.validateShifts(List.of(s), new HrSettings()));
  }

  // ---- payslip template (payslip-template T1.2) -------------------------------------------------

  private static com.inventory.hr.domain.model.PayslipTemplate payslip(String title, String header,
      String footer) {
    return new com.inventory.hr.domain.model.PayslipTemplate(null, null, null, null, null, title,
        header, footer);
  }

  @Test
  void payslipTextsHaveTheirLengthsAfterTrimming() {
    assertDoesNotThrow(() -> validator.validatePayslip(payslip("x".repeat(40),
        "x".repeat(100), "x".repeat(300))));
    assertDoesNotThrow(() -> validator.validatePayslip(payslip("  " + "x".repeat(40) + "  ",
        null, null)));
    assertDoesNotThrow(() -> validator.validatePayslip(payslip("", "", "")));
    assertThrows(ValidationException.class,
        () -> validator.validatePayslip(payslip("x".repeat(41), null, null)));
    assertThrows(ValidationException.class,
        () -> validator.validatePayslip(payslip(null, "x".repeat(101), null)));
    assertThrows(ValidationException.class,
        () -> validator.validatePayslip(payslip(null, null, "x".repeat(301))));
    UpdateHrSettingsRequest r = new UpdateHrSettingsRequest();
    r.setPayslip(payslip("x".repeat(41), null, null));
    assertThrows(ValidationException.class, () -> validator.validate(r));
  }

  @Test
  void payslipTextsArePlainTextAndTheTitleIsOneLine() {
    assertDoesNotThrow(() -> validator.validatePayslip(payslip("Payslip", "Line 1\nLine 2",
        "a\r\nb")));
    assertThrows(ValidationException.class,
        () -> validator.validatePayslip(payslip("Pay\nslip", null, null)));
    assertThrows(ValidationException.class,
        () -> validator.validatePayslip(payslip(null, "be\u0007ll", null)));
    assertThrows(ValidationException.class, () -> validator.validatePayslip(null));
  }

  @Test
  void anUnknownLayoutOrColourIsRefusedWhenTheRequestIsRead() throws Exception {
    com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();

    com.inventory.hr.domain.model.PayslipTemplate ok = json.readValue(
        "{\"layout\":\"COMPACT\",\"accent\":\"MAROON\"}",
        com.inventory.hr.domain.model.PayslipTemplate.class);

    assertEquals(com.inventory.hr.domain.model.enums.PayslipLayout.COMPACT, ok.getLayout());
    assertThrows(com.fasterxml.jackson.databind.JsonMappingException.class, () -> json.readValue(
        "{\"accent\":\"ORANGE\"}", com.inventory.hr.domain.model.PayslipTemplate.class));
    assertThrows(com.fasterxml.jackson.databind.JsonMappingException.class, () -> json.readValue(
        "{\"layout\":\"FANCY\"}", com.inventory.hr.domain.model.PayslipTemplate.class));
  }
}
