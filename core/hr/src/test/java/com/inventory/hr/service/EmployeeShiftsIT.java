package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrAuditEvent;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.rest.dto.request.SaveAttendanceDaysRequest;
import com.inventory.hr.rest.dto.request.ShiftChangeRequest;
import com.inventory.hr.rest.dto.request.UpdateHrSettingsRequest;
import com.inventory.hr.rest.dto.response.AttendanceRowResponse;
import com.inventory.hr.rest.dto.response.HrSettingsResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Employee shifts against a real MongoDB (employee-shifts S1–S3, design "Tests"): a shift given
 * from a date drives the late mark from that date on, own hours are cleared, every change is
 * audited, and a shift in use cannot be removed. Runs only with {@code -Dstockkart.test.mongo.uri}.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class EmployeeShiftsIT {

  private static final String OWNER = "owner-1";
  private static HrMongoItSupport it;

  @BeforeAll
  static void setUp() {
    it = new HrMongoItSupport("shifts_it");
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  private static AttendanceRowResponse present(String shop, Employee e, String date, String in) {
    SaveAttendanceDaysRequest.Row row =
        new SaveAttendanceDaysRequest.Row(e.getId(), date, "PRESENT", in, "15:00", null);
    it.attendance.saveDays(OWNER, shop, new SaveAttendanceDaysRequest(new ArrayList<>(
        List.of(row))));
    return it.attendance.daily(OWNER, shop, date).getRows().stream()
        .filter(r -> r.getEmployeeId().equals(e.getId())).findFirst().orElseThrow();
  }

  @Test
  void aShiftGivenFromADateDrivesTheLateMarkFromThatDateOn() {
    String shop = "shop-shifts";
    UpdateHrSettingsRequest first = new UpdateHrSettingsRequest();
    first.setShifts(new ArrayList<>(List.of(new HrSettings.Shift(null, "Morning", "07:00",
        "15:00", null, null, null, 5))));
    HrSettingsResponse saved = it.settings.update(OWNER, shop, first);
    String morning = saved.getShifts().get(0).getId();
    Employee asha = it.employee(shop, "EMP-001", "Asha", null);
    asha.setWorkStart("10:00");
    asha.setWorkEnd("18:00");
    asha = it.template.save(asha);
    Employee bala = it.employee(shop, "EMP-002", "Bala", null);

    var result = it.employees.changeShifts(OWNER, shop,
        new ShiftChangeRequest(List.of(asha.getId(), bala.getId()), morning, "2025-03-10"));

    assertEquals(2, result.getChanged());
    assertEquals(1, result.getOwnHoursCleared());
    Employee stored = it.template.findById(asha.getId(), Employee.class);
    assertNull(stored.getWorkStart(), "own hours cleared (D7)");
    assertEquals(1, stored.getShiftChanges().size());
    // 07:20 is late against the shift's 07:00 + 5, not against the shop's 09:00 + 15
    assertTrue(present(shop, bala, "2025-03-12", "07:20").isLate());
    assertFalse(present(shop, bala, "2025-03-12", "07:05").isLate());
    // before the shift starts the shop's hours apply
    assertFalse(present(shop, bala, "2025-03-07", "07:20").isLate());
    assertEquals("Morning",
        it.attendance.history(OWNER, shop, bala.getId(), "2025-03-12").getShiftName());
    assertNull(it.attendance.history(OWNER, shop, bala.getId(), "2025-03-07").getShiftName());

    // the list shows today's shift
    var row = it.employees.list(OWNER, shop, null, null, null, 0, 20).getItems().stream()
        .filter(r -> r.getId().equals(bala.getId())).findFirst().orElseThrow();
    assertEquals("Morning", row.getShiftToday().getName());
    assertEquals(WorkHours.Source.SHIFT, row.getHoursSource());
    assertEquals(2, it.settings.get(OWNER, shop).getShifts().get(0).getActiveEmployees());

    long audits = it.template.count(Query.query(Criteria.where("shopId").is(shop)
        .and("entityType").is("EMPLOYEE")), HrAuditEvent.class);
    assertEquals(2, audits, "one audit row per employee");

    // in use today: cannot be removed
    UpdateHrSettingsRequest remove = new UpdateHrSettingsRequest();
    remove.setRevision(it.settings.get(OWNER, shop).getRevision());
    remove.setShifts(new ArrayList<>());
    BaseException refused = assertThrows(BaseException.class,
        () -> it.settings.update(OWNER, shop, remove));
    assertEquals(ErrorCode.HR_SHIFT_IN_USE, refused.getErrorCode());
    assertEquals("2 employees are on Morning. Move them first.", refused.getMessage());

    // back to the shop's hours, then the shift may go; past days fall back to the shop's hours
    it.employees.changeShifts(OWNER, shop,
        new ShiftChangeRequest(List.of(asha.getId(), bala.getId()), null, "2025-03-10"));
    remove.setRevision(it.settings.get(OWNER, shop).getRevision());
    assertTrue(it.settings.update(OWNER, shop, remove).getShifts().isEmpty());
    assertFalse(it.attendance.daily(OWNER, shop, "2025-03-12").getRows().stream()
        .filter(r -> r.getEmployeeId().equals(bala.getId())).findFirst().orElseThrow()
        .isLate());
  }
}
