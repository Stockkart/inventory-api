package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.PunchFlag;
import com.inventory.hr.domain.model.enums.PunchSource;
import com.inventory.hr.utils.HrDateUtils;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PunchDayDeriverTest {

  private static final LocalDate DAY = LocalDate.of(2025, 4, 8);
  private static final LocalTime END = LocalTime.of(21, 0);

  static Punch at(String id, LocalDate date, String hhmm) {
    Punch p = new Punch();
    p.setId(id);
    p.setAt(LocalDateTime.of(date, LocalTime.parse(hhmm)).atZone(HrDateUtils.ZONE).toInstant());
    p.setLocalDate(HrDateUtils.format(date));
    p.setSource(PunchSource.SELF);
    return p;
  }

  static Punch app(String id, LocalDate date, String hhmm, PunchFlag... flags) {
    Punch p = at(id, date, hhmm);
    p.setSource(PunchSource.BIOMETRIC_APP);
    p.setFlags(new ArrayList<>(Arrays.asList(flags)));
    return p;
  }

  private static PunchDayDeriver.Derived derive(LocalDate today, LocalTime now, Punch... punches) {
    return PunchDayDeriver.derive(new ArrayList<>(Arrays.asList(punches)), DAY, today, now, END);
  }

  @Test
  void noPunchesGiveAnEmptyDay() {
    PunchDayDeriver.Derived d = derive(DAY.plusDays(1), LocalTime.NOON);

    assertTrue(d.isEmpty());
    assertNull(d.inTime());
    assertNull(d.outTime());
    assertEquals(0, d.punchCount());
    assertFalse(d.missingCheckOut());
    assertNull(d.primarySource());
    assertTrue(d.flags().isEmpty());
  }

  @Test
  void thePrimarySourceIsThatOfTheEarliestPunchWhateverTheInputOrder() {
    // R8.2: My HR at 09:00, app at 13:00 → phone icon; the reverse → fingerprint icon
    PunchDayDeriver.Derived selfFirst = derive(DAY, LocalTime.NOON,
        app("b", DAY, "13:00"), at("a", DAY, "09:00"));
    PunchDayDeriver.Derived appFirst = derive(DAY, LocalTime.NOON,
        at("b", DAY, "13:00"), app("a", DAY, "09:00"));

    assertEquals(PunchSource.SELF, selfFirst.primarySource());
    assertEquals(PunchSource.BIOMETRIC_APP, appFirst.primarySource());
  }

  @Test
  void aPunchMinutesAfterAnotherStillCounts() {
    // team-app-fixes R13.1: no duplicate window; 09:03 is the check-out, 18:00 a new check-in
    PunchDayDeriver.Derived d = derive(DAY, LocalTime.NOON,
        at("a", DAY, "09:00"), app("b", DAY, "09:03"), app("c", DAY, "18:00"));

    assertEquals(PunchSource.SELF, d.primarySource());
    assertEquals(List.of("a", "b", "c"), d.punches().stream().map(Punch::getId).toList());
    assertEquals(List.of(new AttendanceSession("09:00", "09:03"),
        new AttendanceSession("18:00", null)), d.sessions());
    assertEquals(3, d.workedMinutes());
  }

  @Test
  void flagsAreTheUnionOverEveryPunch() {
    // R8.4: a flag on a punch two minutes after the last one is a chip too
    PunchDayDeriver.Derived d = derive(DAY, LocalTime.NOON,
        app("a", DAY, "09:00", PunchFlag.FAKE_LOCATION),
        app("b", DAY, "09:02", PunchFlag.OUTSIDE_SHOP),
        app("c", DAY, "18:00", PunchFlag.RECORDED_OFFLINE, PunchFlag.LOW_ACCURACY));

    assertEquals(Set.of(PunchFlag.FAKE_LOCATION, PunchFlag.OUTSIDE_SHOP,
        PunchFlag.RECORDED_OFFLINE, PunchFlag.LOW_ACCURACY), d.flags());
  }

  @Test
  void inIsTheFirstPunchAndOutTheLastCheckOutInIndianTime() {
    PunchDayDeriver.Derived d = derive(DAY, LocalTime.NOON,
        at("d", DAY, "18:30"), at("a", DAY, "09:12"), at("b", DAY, "13:00"),
        at("c", DAY, "13:45"));

    assertEquals("09:12", d.inTime());
    assertEquals("18:30", d.outTime());
    assertEquals(4, d.punchCount());
    // 09:12–13:00 (228) + 13:45–18:30 (285): the time away is not worked
    assertEquals(513, d.workedMinutes());
    assertEquals(List.of(new AttendanceSession("09:12", "13:00"),
        new AttendanceSession("13:45", "18:30")), d.sessions());
    assertFalse(d.missingCheckOut());
  }

  @Test
  void anOddCountLeavesTheLastSessionOpenAddingNothing() {
    // the next day: DAY is over
    PunchDayDeriver.Derived d = derive(DAY.plusDays(1), LocalTime.NOON,
        at("c", DAY, "18:30"), at("a", DAY, "09:12"), at("b", DAY, "13:00"));

    assertEquals("09:12", d.inTime());
    assertEquals("13:00", d.outTime());
    assertEquals(3, d.punchCount());
    assertEquals(228, d.workedMinutes());
    assertEquals(new AttendanceSession("18:30", null), d.sessions().get(1));
    assertEquals(PunchDirection.OUT, d.nextDirection());
    assertTrue(d.missingCheckOut());
  }

  @Test
  void directionsAlternateByOrderWhateverWasStored() {
    Punch a = at("a", DAY, "09:00");
    Punch b = at("b", DAY, "13:00");
    Punch c = at("c", DAY, "13:45");
    Punch soon = at("x", DAY, "13:47");
    // the old rule stored every later punch as OUT
    b.setDirection(PunchDirection.OUT);
    c.setDirection(PunchDirection.OUT);
    PunchDayDeriver.Derived d = derive(DAY, LocalTime.NOON, c, soon, a, b);

    assertEquals(PunchDirection.IN, d.directionOf(a));
    assertEquals(PunchDirection.OUT, d.directionOf(b));
    assertEquals(PunchDirection.IN, d.directionOf(c));
    assertEquals(PunchDirection.OUT, d.directionOf(soon), "two minutes later is the check-out");
    assertEquals(PunchDirection.IN, d.nextDirection());
  }

  @Test
  void aNewPunchTakesTheDirectionOfItsPlace() {
    List<Punch> stored = List.of(at("a", DAY, "09:00"), at("b", DAY, "13:00"));
    Punch late = at(null, DAY, "18:00");
    Punch offlineEarly = at(null, DAY, "08:00");
    Punch soon = at(null, DAY, "13:02");
    Punch between = at(null, DAY, "09:01");

    assertEquals(PunchDirection.IN, PunchDayDeriver.directionFor(stored, late));
    assertEquals(PunchDirection.IN, PunchDayDeriver.directionFor(stored, offlineEarly));
    assertEquals(PunchDirection.IN, PunchDayDeriver.directionFor(stored, soon));
    assertEquals(PunchDirection.OUT, PunchDayDeriver.directionFor(stored, between));
    assertEquals(PunchDirection.IN, PunchDayDeriver.directionFor(List.of(), late));
  }

  @Test
  void everyPunchCountsHoweverCloseToThePreviousOne() {
    // 09:00, 09:04, 09:08, 09:12:59 → two sessions, nothing dropped
    Punch late = at("d", DAY, "09:12");
    late.setAt(late.getAt().plusSeconds(59));
    PunchDayDeriver.Derived d = derive(DAY, LocalTime.NOON,
        at("a", DAY, "09:00"), at("b", DAY, "09:04"), at("c", DAY, "09:08"), late);

    assertEquals(4, d.punchCount());
    assertEquals(List.of("a", "b", "c", "d"), d.punches().stream().map(Punch::getId).toList());
    assertEquals("09:12", d.outTime());
    assertEquals(List.of(new AttendanceSession("09:00", "09:04"),
        new AttendanceSession("09:08", "09:12")), d.sessions());
  }

  @Test
  void twoPunchesInTheSameMinuteAreBothKept() {
    Punch second = at("b", DAY, "09:00");
    second.setAt(second.getAt().plusSeconds(30));
    PunchDayDeriver.Derived d = derive(DAY, LocalTime.NOON, at("a", DAY, "09:00"), second);

    assertEquals(2, d.punchCount());
    assertEquals(List.of(new AttendanceSession("09:00", "09:00")), d.sessions());
    assertNull(d.workedMinutes(), "a session of no whole minute adds nothing");
    assertEquals(PunchDirection.IN, d.nextDirection());
  }

  @Test
  void onePunchHasNoOutTime() {
    PunchDayDeriver.Derived d = derive(DAY, LocalTime.NOON, at("a", DAY, "09:00"));

    assertEquals("09:00", d.inTime());
    assertNull(d.outTime());
    assertNull(d.workedMinutes());
    assertEquals(1, d.punchCount());
  }

  @Test
  void onePunchMissesTheCheckOutOnceTheDayIsOverOrAfterWorkEnd() {
    Punch only = at("a", DAY, "09:00");

    assertFalse(derive(DAY, LocalTime.of(20, 59), only).missingCheckOut(), "before work end");
    assertTrue(derive(DAY, END, only).missingCheckOut(), "at work end");
    assertTrue(derive(DAY.plusDays(1), LocalTime.of(0, 1), only).missingCheckOut(), "next day");
    assertFalse(derive(DAY.plusDays(1), LocalTime.NOON, only, at("b", DAY, "18:00"))
        .missingCheckOut(), "checked out");
  }

  @Test
  void withoutAWorkEndOnlyAPastDayMisses() {
    assertFalse(PunchDayDeriver.isMissingCheckOut(1, DAY, DAY, LocalTime.MAX, null));
    assertTrue(PunchDayDeriver.isMissingCheckOut(1, DAY, DAY.plusDays(1), LocalTime.MIN, null));
    assertFalse(PunchDayDeriver.isMissingCheckOut(null, DAY, DAY.plusDays(1), LocalTime.MIN,
        null));
  }

  @Test
  void nullsAndPunchesWithoutATimeAreIgnored() {
    Punch noTime = new Punch();
    List<Punch> punches = new ArrayList<>();
    punches.add(null);
    punches.add(noTime);
    punches.add(at("a", DAY, "10:00"));

    PunchDayDeriver.Derived d = PunchDayDeriver.derive(punches, DAY, DAY, LocalTime.NOON, END);

    assertEquals(1, d.punchCount());
    assertEquals("10:00", d.inTime());
  }
}
