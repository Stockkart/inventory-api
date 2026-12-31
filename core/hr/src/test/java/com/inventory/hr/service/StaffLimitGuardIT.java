package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.user.api.ShopOwners;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.util.ReflectionTestUtils;

/** The staff count query against a real MongoDB: who a shop's plan has to pay for. */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class StaffLimitGuardIT {

  private static final String SHOP = "shop-count";
  private static final String OWNER = "owner-1";
  private static HrMongoItSupport it;

  @BeforeAll
  static void setUp() {
    it = new HrMongoItSupport("staffcount");
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  @Test
  void countsActiveAndStillLeavingStaffOfThisShopButNeverTheOwner() {
    LocalDate today = HrDateUtils.today();
    save(SHOP, "EMP-001", EmployeeStatus.ACTIVE, null, null);
    save(SHOP, "EMP-002", EmployeeStatus.ACTIVE, null, OWNER);
    save(SHOP, "EMP-003", EmployeeStatus.EXITED, today, null);
    save(SHOP, "EMP-004", EmployeeStatus.EXITED, today.plusDays(1), null);
    save(SHOP, "EMP-005", EmployeeStatus.EXITED, null, null);
    save("shop-other", "EMP-001", EmployeeStatus.ACTIVE, null, null);
    ShopOwners owners = mock(ShopOwners.class);
    when(owners.ownersOf(List.of(SHOP)))
        .thenReturn(Map.of(SHOP, new ShopOwners.ShopOwner(OWNER, "O", null, null)));
    StaffLimitGuard guard = new StaffLimitGuard();
    ReflectionTestUtils.setField(guard, "shopOwners", owners);
    ReflectionTestUtils.setField(guard, "mongoTemplate", it.template);

    assertEquals(2, guard.countedStaff(SHOP));
  }

  private static void save(String shopId, String code, EmployeeStatus status, LocalDate exit,
      String userId) {
    Employee e = new Employee();
    e.setShopId(shopId);
    e.setCode(code);
    e.setName(code);
    e.setStatus(status);
    e.setExitDate(exit != null ? HrDateUtils.format(exit) : null);
    e.setUserId(userId);
    it.template.insert(e);
  }
}
