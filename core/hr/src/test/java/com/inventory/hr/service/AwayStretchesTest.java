package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.PresenceEventKind;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Away stretches of a day (away-alerts L4.2). */
class AwayStretchesTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 29);
  private static final AwayStretches.Rule TEN_ANY_TIME =
      new AwayStretches.Rule(10, false, LocalTime.of(9, 0), LocalTime.of(21, 0));

  private static Instant at(String hhmm) {
    return DAY.atTime(LocalTime.parse(hhmm)).atZone(HrDateUtils.ZONE).toInstant();
  }

  private static AwayStretches.Event left(String id, String hhmm) {
    return new AwayStretches.Event(id, PresenceEventKind.LEFT, at(hhmm));
  }

  private static AwayStretches.Event back(String id, String hhmm) {
    return new AwayStretches.Event(id, PresenceEventKind.RETURNED, at(hhmm));
  }

  private static AwayStretches.Session session(String in, String out) {
    return new AwayStretches.Session(at(in), out != null ? at(out) : null);
  }

  @Test
  void aLeftToTheNextReturnedIsOneStretch() {
    List<AwayStretches.Stretch> s = AwayStretches.of(
        List.of(left("a", "14:05"), back("b", "14:30")), List.of(session("09:00", "18:00")), DAY,
        at("20:00"));
    assertEquals(1, s.size());
    assertEquals("a", s.get(0).leftId());
    assertEquals("14:05", s.get(0).fromText());
    assertEquals("14:30", s.get(0).toText());
    assertEquals(25, s.get(0).minutes());
    assertEquals(AwayStretches.End.RETURNED, s.get(0).endedBy());
    assertFalse(s.get(0).open());
  }

  @Test
  void theCheckOutEndsAStretchWithNoReturn() {
    List<AwayStretches.Stretch> s = AwayStretches.of(List.of(left("a", "17:00")),
        List.of(session("09:00", "17:40")), DAY, at("20:00"));
    assertEquals(1, s.size());
    assertEquals("17:40", s.get(0).toText());
    assertEquals(AwayStretches.End.CHECKED_OUT, s.get(0).endedBy());
    assertEquals(40, s.get(0).minutes());
  }

  @Test
  void stillAwayIsMeasuredToNowAndOpen() {
    List<AwayStretches.Stretch> s = AwayStretches.of(List.of(left("a", "14:05")),
        List.of(session("09:00", null)), DAY, at("14:20"));
    assertEquals(1, s.size());
    assertTrue(s.get(0).open());
    assertNull(s.get(0).toText());
    assertEquals(15, s.get(0).minutes());
  }

  @Test
  void aPastDayWithoutCheckOutEndsAtMidnight() {
    List<AwayStretches.Stretch> s = AwayStretches.of(List.of(left("a", "22:00")),
        List.of(session("09:00", null)), DAY, at("09:00").plusSeconds(86_400 * 2));
    assertEquals(AwayStretches.End.DAY_END, s.get(0).endedBy());
    assertEquals(120, s.get(0).minutes());
    assertNull(s.get(0).toText());
  }

  @Test
  void eventsOutsideACheckInAndRepeatsAreIgnored() {
    List<AwayStretches.Stretch> s = AwayStretches.of(List.of(
        left("before", "08:30"), back("orphan", "09:30"), left("a", "11:00"), left("again", "11:05"),
        back("b", "11:20"), back("b2", "11:25"), left("afterOut", "19:00")),
        List.of(session("09:00", "18:00")), DAY, at("20:00"));
    assertEquals(1, s.size());
    assertEquals("a", s.get(0).leftId());
    assertEquals("11:20", s.get(0).toText());
  }

  @Test
  void aStretchNeverRunsIntoTheNextSession() {
    List<AwayStretches.Stretch> s = AwayStretches.of(List.of(left("a", "12:50"),
        back("b", "14:10")), List.of(session("09:00", "13:00"), session("14:00", "18:00")), DAY,
        at("20:00"));
    assertEquals(1, s.size());
    assertEquals(AwayStretches.End.CHECKED_OUT, s.get(0).endedBy());
    assertEquals("13:00", s.get(0).toText());
  }

  @Test
  void otherDaysEventsAreNotThisDays() {
    AwayStretches.Event yesterday = new AwayStretches.Event("y", PresenceEventKind.LEFT,
        at("14:00").minusSeconds(86_400));
    assertTrue(AwayStretches.of(List.of(yesterday), List.of(session("00:00", null)), DAY, null)
        .isEmpty());
  }

  @Test
  void aStretchCountsFromTheLimitAndWithWorkHoursOnlyWhenItOverlapsThem() {
    AwayStretches.Stretch nine = AwayStretches.of(List.of(left("a", "14:00"),
        back("b", "14:09")), List.of(session("09:00", null)), DAY, at("20:00")).get(0);
    AwayStretches.Stretch ten = AwayStretches.of(List.of(left("a", "14:00"),
        back("b", "14:10")), List.of(session("09:00", null)), DAY, at("20:00")).get(0);
    assertFalse(AwayStretches.counts(nine, DAY, TEN_ANY_TIME));
    assertTrue(AwayStretches.counts(ten, DAY, TEN_ANY_TIME));

    AwayStretches.Stretch evening = AwayStretches.of(List.of(left("a", "21:10"),
        back("b", "21:40")), List.of(session("09:00", null)), DAY, at("23:00")).get(0);
    AwayStretches.Rule hours = new AwayStretches.Rule(10, true, LocalTime.of(9, 0),
        LocalTime.of(21, 0));
    assertFalse(AwayStretches.counts(evening, DAY, hours));
    assertTrue(AwayStretches.counts(evening, DAY, TEN_ANY_TIME));
    AwayStretches.Stretch across = AwayStretches.of(List.of(left("a", "20:50"),
        back("b", "21:20")), List.of(session("09:00", null)), DAY, at("23:00")).get(0);
    assertTrue(AwayStretches.counts(across, DAY, hours));
  }

  @Test
  void countingKeepsOnlyCountingStretchesAndTotalsTheirMinutes() {
    List<AwayStretches.Stretch> counting = AwayStretches.counting(List.of(left("a", "11:00"),
        back("b", "11:04"), left("c", "14:05"), back("d", "14:30")),
        List.of(session("09:00", "18:00")), DAY, at("20:00"), TEN_ANY_TIME);
    assertEquals(1, counting.size());
    assertEquals(25, AwayStretches.totalMinutes(counting));
    assertNull(AwayStretches.totalMinutes(List.of()));
  }

  @Test
  void checkedInFollowsThePunchOrder() {
    List<Punch> punches = new ArrayList<>();
    for (String t : List.of("09:00", "13:00", "14:00")) {
      Punch p = new Punch();
      p.setId(t);
      p.setAt(at(t));
      punches.add(p);
    }
    assertFalse(AwayStretches.checkedInAt(punches, at("08:59")));
    assertTrue(AwayStretches.checkedInAt(punches, at("09:00")));
    assertTrue(AwayStretches.checkedInAt(punches, at("12:59")));
    assertFalse(AwayStretches.checkedInAt(punches, at("13:00")));
    assertFalse(AwayStretches.checkedInAt(punches, at("13:30")));
    assertTrue(AwayStretches.checkedInAt(punches, at("16:00")));
    assertFalse(AwayStretches.checkedInAt(List.of(), at("16:00")));
  }

  @Test
  void storedSessionsKeepAnEventInTheCheckOutMinuteInside() {
    List<AwayStretches.Session> s = AwayStretches.sessionsOfDay(List.of(
        new AttendanceSession("09:00", "13:00"), new AttendanceSession("14:00", null),
        new AttendanceSession(null, "15:00")), DAY);
    assertEquals(2, s.size());
    assertEquals(at("13:00").plusSeconds(59), s.get(0).out());
    assertNull(s.get(1).out());
  }
}
