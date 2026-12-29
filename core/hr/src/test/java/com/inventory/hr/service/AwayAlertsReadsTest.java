package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.enums.OutsideAction;
import com.inventory.hr.domain.model.enums.PresenceEventKind;
import com.inventory.hr.rest.dto.response.AppLocationSettingsResponse;
import com.inventory.hr.rest.dto.response.AttendanceRowResponse;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What the phone and the registers read of Away alerts (away-alerts L2.3, L4.4): the app's
 * location settings, the daily row's away sessions and the month cell's flag.
 */
class AwayAlertsReadsTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 29);

  private static Instant at(String hhmm) {
    return DAY.atTime(LocalTime.parse(hhmm)).atZone(HrDateUtils.ZONE).toInstant();
  }

  private static HrSettings.AttendanceCapture capture(boolean awayOn) {
    HrSettings.AttendanceCapture c = new HrSettings.AttendanceCapture(false, true, true, 12.97,
        77.59, 150, OutsideAction.FLAG);
    c.setAwayAlerts(new HrSettings.AwayAlerts(awayOn, 15, true, true, true));
    return c;
  }

  private static HrSettings settings(boolean awayOn) {
    HrSettings s = HrSettingsService.withDefaults(null, "shop");
    s.setAttendanceCapture(HrSettingsService.captureWithDefaults(capture(awayOn)));
    return s;
  }

  private static Employee employee(Boolean exempt) {
    Employee e = new Employee();
    e.setId("e1");
    e.setName("Ravi Kumar");
    e.setAwayAlertsExempt(exempt);
    return e;
  }

  @Test
  void thePhoneGetsAwayAlertsOnlyWhenInForceAndNotLeftOut() throws Exception {
    AppLocationSettingsResponse on =
        DevicePairingService.locationSettings(capture(true), employee(null));
    assertEquals(15, on.getAwayAlerts().awayAfterMinutes());
    assertEquals("{\"awayAfterMinutes\":15}",
        new ObjectMapper().writeValueAsString(on.getAwayAlerts()));

    assertNull(DevicePairingService.locationSettings(capture(true), employee(true))
        .getAwayAlerts());
    assertNull(DevicePairingService.locationSettings(capture(false), employee(false))
        .getAwayAlerts());
    HrSettings.AttendanceCapture noApp = capture(true);
    noApp.setBiometricApp(false);
    assertNull(DevicePairingService.locationSettings(noApp, employee(false)).getAwayAlerts());
    HrSettings.AttendanceCapture noCheck = capture(true);
    noCheck.setLocationCheck(false);
    assertNull(DevicePairingService.locationSettings(noCheck, employee(false)).getAwayAlerts());
    assertNull(DevicePairingService.locationSettings(capture(true)).getAwayAlerts(),
        "no employee, no alerts");
  }

  @Test
  void theDailyRowCarriesTheCountingStretchesAndTheirMinutes() {
    AttendanceRowResponse row = new AttendanceRowResponse();
    PunchDayService.DaySummary summary = new PunchDayService.DaySummary(Set.of(), null, 2,
        List.of(new AttendanceSession("09:00", "18:00")), List.of(at("09:00"), at("18:00")));
    List<AwayStretches.Event> events = List.of(
        new AwayStretches.Event("a", PresenceEventKind.LEFT, at("11:00")),
        new AwayStretches.Event("b", PresenceEventKind.RETURNED, at("11:05")),
        new AwayStretches.Event("c", PresenceEventKind.LEFT, at("14:05")),
        new AwayStretches.Event("d", PresenceEventKind.RETURNED, at("14:30")),
        new AwayStretches.Event("e", PresenceEventKind.LEFT, at("17:30")));

    AttendanceService.addAway(row, events, summary, DAY, at("20:00"), settings(true),
        employee(null));

    assertEquals(2, row.getAwaySessions().size());
    assertEquals("14:05", row.getAwaySessions().get(0).getFrom());
    assertEquals("14:30", row.getAwaySessions().get(0).getTo());
    assertEquals("17:30", row.getAwaySessions().get(1).getFrom());
    assertEquals("18:00", row.getAwaySessions().get(1).getTo(), "the check-out ends it");
    assertEquals(55, row.getAwayMinutes());
  }

  @Test
  void aDayWithoutEventsOrPunchesHasNoAwayTime() {
    AttendanceRowResponse row = new AttendanceRowResponse();
    AttendanceService.addAway(row, null, null, DAY, at("20:00"), settings(true), employee(null));
    assertTrue(row.getAwaySessions().isEmpty());
    assertNull(row.getAwayMinutes());
    AttendanceService.addAway(row, List.of(new AwayStretches.Event("a", PresenceEventKind.LEFT,
        at("11:00"))), null, DAY, at("20:00"), settings(true), employee(null));
    assertNull(row.getAwayMinutes(), "no punch: never checked in");
  }

  @Test
  void theMonthCellIsFlaggedFromTheStoredDaysSessions() {
    AttendanceDay mark = new AttendanceDay();
    mark.setSessions(List.of(new AttendanceSession("09:00", "18:00")));
    List<AwayStretches.Event> events = List.of(
        new AwayStretches.Event("a", PresenceEventKind.LEFT, at("14:05")),
        new AwayStretches.Event("b", PresenceEventKind.RETURNED, at("14:30")));
    assertTrue(AttendanceService.awayFromShop(events, mark, DAY, at("20:00"), settings(true),
        employee(null)));
    List<AwayStretches.Event> short10 = List.of(
        new AwayStretches.Event("a", PresenceEventKind.LEFT, at("14:05")),
        new AwayStretches.Event("b", PresenceEventKind.RETURNED, at("14:15")));
    assertFalse(AttendanceService.awayFromShop(short10, mark, DAY, at("20:00"), settings(true),
        employee(null)), "under the shop's 15 minutes");
    assertFalse(AttendanceService.awayFromShop(events, null, DAY, at("20:00"), settings(true),
        employee(null)));
  }

  @Test
  void theAlertTextsNameTheTimeOnly() {
    assertEquals("Ravi Kumar left the shop area at 14:05",
        WorkerNotificationTexts.presenceAway("Ravi Kumar", "14:05"));
    assertEquals("You left the shop area at 14:05. Check out if you are leaving.",
        WorkerNotificationTexts.presenceAwaySelf("14:05"));
  }
}
