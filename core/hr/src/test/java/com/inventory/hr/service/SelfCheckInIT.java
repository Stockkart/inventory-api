package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.hr.domain.model.AttendanceDay;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.Punch;
import com.inventory.hr.domain.model.enums.AttendanceSource;
import com.inventory.hr.domain.model.enums.AttendanceStatus;
import com.inventory.hr.domain.model.enums.OutsideAction;
import com.inventory.hr.rest.dto.request.SelfCheckInRequest;
import com.inventory.hr.utils.HrDateUtils;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Punch storage and day derivation against a real MongoDB (R2–R4), and (hr-improvements R4) the
 * browser check-in refusing even when a stored switch says on. Runs
 * only with {@code -Dstockkart.test.mongo.uri=…}; every test uses its own shop.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class SelfCheckInIT {

  private static final double SHOP_LAT = 12.9716;
  private static final double SHOP_LNG = 77.5946;
  private static final double EMPLOYEE_LAT = 12.971837;
  private static final double EMPLOYEE_LNG = 77.594711;
  private static HrMongoItSupport it;

  @BeforeAll
  static void setUp() {
    it = new HrMongoItSupport("selfcheckin");
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  private static void settings(String shop, OutsideAction action) {
    HrSettings s = new HrSettings();
    s.setShopId(shop);
    // no weekly off today, whatever weekday the test runs on
    s.getWeeklyOffSchedule().add(new HrSettings.WeeklyOffEntry("0000-01",
        List.of(HrDateUtils.today().plusDays(1).getDayOfWeek())));
    s.setAttendanceCapture(new HrSettings.AttendanceCapture(true, null, action != null, SHOP_LAT,
        SHOP_LNG, 100, action));
    it.template.insert(s);
  }

  private static SelfCheckInRequest near(double accuracy) {
    SelfCheckInRequest r = new SelfCheckInRequest();
    r.setLat(EMPLOYEE_LAT);
    r.setLng(EMPLOYEE_LNG);
    r.setAccuracy(accuracy);
    return r;
  }

  private static String today() {
    return HrDateUtils.format(HrDateUtils.today());
  }

  private static AttendanceDay day(String shop, Employee e) {
    return it.template.findOne(Query.query(Criteria.where("shopId").is(shop)
        .and("employeeId").is(e.getId()).and("date").is(today())), AttendanceDay.class);
  }

  private static long punches(String shop) {
    return it.template.count(Query.query(Criteria.where("shopId").is(shop)), Punch.class);
  }

  @Test
  void anOlderResultNeverOverwritesANewerOne() {
    String shop = "shop-race";
    settings(shop, null);
    Employee e = it.employee(shop, "EMP-001", "Dev", "user-dev");
    HrSettings s = HrSettingsService.withDefaults(null, shop);
    Instant nine = HrDateUtils.today().atStartOfDay(HrDateUtils.ZONE).toInstant()
        .plusSeconds(9 * 3600);
    Punch in = new Punch();
    in.setAt(nine);
    Punch out = new Punch();
    out.setAt(nine.plusSeconds(8 * 3600));
    PunchDayDeriver.Derived two = PunchDayService.derive(List.of(in, out), e, today(), s);
    PunchDayDeriver.Derived one = PunchDayService.derive(List.of(in), e, today(), s);

    assertTrue(it.punchDays.writeDerived(shop, e, today(), s, two) != null);
    assertNull(it.punchDays.writeDerived(shop, e, today(), s, one), "fewer punches: dropped");

    AttendanceDay d = day(shop, e);
    assertEquals(2, d.getPunchCount());
    assertEquals("17:00", d.getOutTime());
  }

  @Test
  void bulkPresentAndSourceLessMarksAreNeverTouched() {
    String shop = "shop-bulk";
    Employee bulk = it.employee(shop, "EMP-001", "Gita", null);
    Employee legacy = it.employee(shop, "EMP-002", "Hari", null);
    for (Employee e : List.of(bulk, legacy)) {
      AttendanceDay d = new AttendanceDay();
      d.setShopId(shop);
      d.setEmployeeId(e.getId());
      d.setDate(today());
      d.setStatus(AttendanceStatus.ABSENT);
      d.setSource(e == bulk ? AttendanceSource.BULK_PRESENT : null);
      it.template.insert(d);
    }
    HrSettings s = HrSettingsService.withDefaults(null, shop);
    Punch p = new Punch();
    p.setAt(Instant.now());
    PunchDayDeriver.Derived one = PunchDayService.derive(List.of(p), bulk, today(), s);

    assertNull(it.punchDays.writeDerived(shop, bulk, today(), s, one));
    assertNull(it.punchDays.writeDerived(shop, legacy, today(), s, one));
    assertEquals(AttendanceSource.BULK_PRESENT, day(shop, bulk).getSource());
    assertEquals(AttendanceStatus.ABSENT, day(shop, bulk).getStatus());
    assertNull(day(shop, legacy).getSource());
    assertEquals(AttendanceStatus.ABSENT, day(shop, legacy).getStatus());
  }

  @Test
  void theDedupeKeyIsUniquePerShop() {
    Punch a = new Punch();
    a.setShopId("shop-dedupe");
    a.setDedupeKey("S:e1:100");
    it.template.insert(a);
    Punch b = new Punch();
    b.setShopId("shop-dedupe");
    b.setDedupeKey("S:e1:100");
    assertThrows(DuplicateKeyException.class, () -> it.template.insert(b));
    Punch other = new Punch();
    other.setShopId("shop-dedupe-2");
    other.setDedupeKey("S:e1:100");
    it.template.insert(other);
  }

  /** hr-improvements R4: a shop whose stored switch is still on refuses every browser punch. */
  @Test
  void aStoredOnSwitchStillRefusesEveryBrowserCheckInAndStoresNothing() {
    String shop = "shop-browser-off";
    settings(shop, null);
    it.employee(shop, "EMP-001", "Asha", "user-asha");

    assertEquals(ErrorCode.HR_SELF_CHECKIN_OFF.getMessage(),
        it.selfCheckIn.status(shop, "user-asha").getReason());
    BaseException off = assertThrows(BaseException.class,
        () -> it.selfCheckIn.checkIn(shop, "user-asha", near(5)));
    assertEquals(ErrorCode.HR_SELF_CHECKIN_OFF, off.getErrorCode());
    assertEquals(0, punches(shop));
    assertEquals(0, it.template.count(Query.query(Criteria.where("shopId").is(shop)),
        AttendanceDay.class));
  }
}
