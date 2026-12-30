package com.inventory.hr.validation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.rest.dto.request.MarkUnmarkedPresentRequest;
import com.inventory.hr.rest.dto.request.SaveAttendanceDaysRequest;
import com.inventory.hr.service.WorkDates;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AttendanceDayValidatorTest {

  private static final LocalDate TODAY = LocalDate.of(2025, 4, 15);
  private final AttendanceDayValidator validator = new AttendanceDayValidator();

  private static SaveAttendanceDaysRequest save(SaveAttendanceDaysRequest.Row... rows) {
    return new SaveAttendanceDaysRequest(new ArrayList<>(List.of(rows)));
  }

  private static SaveAttendanceDaysRequest.Row row(String date, String status) {
    return new SaveAttendanceDaysRequest.Row("e1", date, status, null, null, null);
  }

  @Test
  void aNormalRowPasses() {
    SaveAttendanceDaysRequest.Row r = row("2025-04-15", "present");
    r.setInTime("09:00");
    r.setOutTime("18:00");
    assertDoesNotThrow(() -> validator.validateSave(save(r), TODAY));
  }

  @Test
  void futureDatesAreRejected() {
    assertThrows(ValidationException.class,
        () -> validator.validateSave(save(row("2025-04-16", "PRESENT")), TODAY));
  }

  @Test
  void moreThan500RowsAreRejected() {
    List<SaveAttendanceDaysRequest.Row> rows = new ArrayList<>();
    for (int i = 0; i < 501; i++) {
      rows.add(new SaveAttendanceDaysRequest.Row("e" + i, "2025-04-15", "PRESENT", null, null,
          null));
    }
    assertThrows(ValidationException.class,
        () -> validator.validateSave(new SaveAttendanceDaysRequest(rows), TODAY));
  }

  @Test
  void duplicatesBadTimesAndLeaveAreRejected() {
    assertThrows(ValidationException.class, () -> validator.validateSave(
        save(row("2025-04-15", "PRESENT"), row("2025-04-15", "ABSENT")), TODAY));
    SaveAttendanceDaysRequest.Row backwards = row("2025-04-15", "PRESENT");
    backwards.setInTime("18:00");
    backwards.setOutTime("09:00");
    assertThrows(ValidationException.class, () -> validator.validateSave(save(backwards), TODAY));
    SaveAttendanceDaysRequest.Row badTime = row("2025-04-15", "PRESENT");
    badTime.setInTime("24:00");
    assertThrows(ValidationException.class, () -> validator.validateSave(save(badTime), TODAY));
    assertThrows(ValidationException.class,
        () -> validator.validateSave(save(row("2025-04-15", "LEAVE")), TODAY));
    assertThrows(ValidationException.class,
        () -> validator.validateSave(save(row("2025-02-30", "PRESENT")), TODAY));
  }

  @Test
  void unmarkedMeansClear() {
    assertNull(validator.parseStatus("UNMARKED"));
    assertEquals(AttendanceStatus.HALF_DAY, validator.parseStatus("half_day"));
  }

  @Test
  void markUnmarkedTakesUpTo31Dates() {
    List<LocalDate> dates = validator.validateMarkUnmarked(new MarkUnmarkedPresentRequest(
        new ArrayList<>(List.of("2025-04-02", "2025-04-01", "2025-04-02")), null), TODAY);
    assertEquals(List.of(LocalDate.of(2025, 4, 1), LocalDate.of(2025, 4, 2)), dates);
    // a salary month (PayCycle) may span two calendar months, so that is allowed now
    assertEquals(2, validator.validateMarkUnmarked(new MarkUnmarkedPresentRequest(
        new ArrayList<>(List.of("2025-03-31", "2025-04-01")), null), TODAY).size());
    assertThrows(ValidationException.class, () -> validator.validateMarkUnmarked(
        new MarkUnmarkedPresentRequest(new ArrayList<>(List.of("2025-04-16")), null), TODAY));
    assertThrows(ValidationException.class, () -> validator.validateMarkUnmarked(
        new MarkUnmarkedPresentRequest(new ArrayList<>(), null), TODAY));
  }

  private static List<AttendanceSession> sessions(String... times) {
    List<AttendanceSession> list = new ArrayList<>();
    for (int i = 0; i < times.length; i += 2) {
      list.add(new AttendanceSession(times[i], i + 1 < times.length ? times[i + 1] : null));
    }
    return list;
  }

  private SaveAttendanceDaysRequest.Row withSessions(List<AttendanceSession> sessions) {
    SaveAttendanceDaysRequest.Row r = row("2025-04-14", "PRESENT");
    r.setSessions(new ArrayList<>(sessions));
    return r;
  }

  @Test
  void severalSessionsInOrderAreAcceptedAndOnlyTheLastMayBeOpen() {
    assertDoesNotThrow(() -> validator.validateSave(save(withSessions(
        sessions("09:00", "13:00", "13:45", "18:00"))), TODAY));
    assertDoesNotThrow(() -> validator.validateSave(save(withSessions(
        sessions("09:00", "13:00", "13:45"))), TODAY));
    assertThrows(ValidationException.class, () -> validator.validateSave(save(withSessions(
        List.of(new AttendanceSession("09:00", null), new AttendanceSession("13:45", "18:00")))),
        TODAY));
  }

  @Test
  void sessionsMustNotOverlapGoBackwardsOrMissAnIn() {
    assertThrows(ValidationException.class, () -> validator.validateSave(save(withSessions(
        sessions("09:00", "13:00", "12:00", "18:00"))), TODAY));
    assertThrows(ValidationException.class, () -> validator.validateSave(save(withSessions(
        sessions("09:00", "09:00"))), TODAY));
    assertThrows(ValidationException.class, () -> validator.validateSave(save(withSessions(
        List.of(new AttendanceSession(null, "18:00")))), TODAY));
    assertThrows(ValidationException.class, () -> validator.validateSave(save(withSessions(
        sessions("9am", "18:00"))), TODAY));
  }

  @Test
  void atMostTenSessionsADay() {
    List<AttendanceSession> eleven = new ArrayList<>();
    for (int h = 0; h < 11; h++) {
      eleven.add(new AttendanceSession(String.format("%02d:00", h + 1),
          String.format("%02d:30", h + 1)));
    }
    assertThrows(ValidationException.class,
        () -> AttendanceDayValidator.validateSessions(eleven));
    assertDoesNotThrow(() -> AttendanceDayValidator.validateSessions(eleven.subList(0, 10)));
  }

  @Test
  void sessionTimesNeedOnlyBeInOrderWithNoMinimumGap() {
    assertDoesNotThrow(
        () -> AttendanceDayValidator.validateSessions(sessions("09:00", "13:00", "13:01")));
    assertDoesNotThrow(
        () -> AttendanceDayValidator.validateSessions(sessions("23:58", "23:59")));
    ValidationException same = assertThrows(ValidationException.class,
        () -> AttendanceDayValidator.validateSessions(sessions("09:00", "13:00", "13:00")));
    assertEquals("Each time must be after the one before (no overnight sessions)",
        same.getMessage());
  }

  @Test
  void withNightHoursATimeEarlierThanTheOneBeforeIsTheNextMorning() {
    WorkDates.Reading night = new WorkDates.Reading(LocalTime.of(14, 0));
    assertDoesNotThrow(
        () -> AttendanceDayValidator.validateSessions(sessions("22:00", "02:00", "02:30", "06:00"),
            night));
    assertDoesNotThrow(() -> AttendanceDayValidator.validatePair("22:05", "06:10", night));
    assertEquals("Out-time must be after in-time", assertThrows(ValidationException.class,
        () -> AttendanceDayValidator.validatePair("06:10", "05:00", night)).getMessage());
    assertEquals("Each time must be after the one before (night hours: a time before 14:00 is "
        + "the next morning)", assertThrows(ValidationException.class,
            () -> AttendanceDayValidator.validateSessions(
                sessions("22:00", "02:00", "01:00", "06:00"), night)).getMessage());
    // the same day as before (employee-shifts S6.8)
    assertEquals("Out-time must be after in-time on the same day",
        assertThrows(ValidationException.class, () -> AttendanceDayValidator.validatePair(
            "22:05", "06:10", WorkDates.Reading.SAME_DAY)).getMessage());
  }

  @Test
  void aSaveLeavesTheOrderToTheRowsHoursWhenAskedTo() {
    SaveAttendanceDaysRequest.Row r = row("2025-04-14", "PRESENT");
    r.setInTime("22:05");
    r.setOutTime("06:10");
    assertThrows(ValidationException.class, () -> validator.validateSave(save(r), TODAY));
    assertDoesNotThrow(() -> validator.validateSave(save(r), TODAY, true));
    assertDoesNotThrow(() -> AttendanceDayValidator.validateTimes(r,
        new WorkDates.Reading(LocalTime.of(14, 0))));
    r.setOutTime("25:00");
    assertThrows(ValidationException.class, () -> validator.validateSave(save(r), TODAY, true));
  }
}
