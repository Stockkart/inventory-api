package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.EntitlementException;
import com.inventory.hr.api.port.StaffLimitPort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.user.api.ShopOwners;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

@ExtendWith(MockitoExtension.class)
class StaffLimitGuardTest {

  private static final String SHOP = "shop-1";
  private static final String OWNER = "owner-1";

  @Mock private StaffLimitPort staffLimits;
  @Mock private ShopOwners shopOwners;
  @Mock private MongoTemplate mongoTemplate;
  @InjectMocks private StaffLimitGuard guard;

  private void full() {
    when(staffLimits.staffLimit(SHOP)).thenReturn(3);
    owner();
    when(mongoTemplate.count(any(Query.class), eq(Employee.class))).thenReturn(3L);
  }

  private void owner() {
    when(shopOwners.ownersOf(List.of(SHOP)))
        .thenReturn(Map.of(SHOP, new ShopOwners.ShopOwner(OWNER, "O", null, null)));
  }

  private static Employee employee(EmployeeStatus status, String exitDate, String userId) {
    Employee e = new Employee();
    e.setStatus(status);
    e.setExitDate(exitDate);
    e.setUserId(userId);
    return e;
  }

  private static Employee leaving(int daysFromToday) {
    return employee(EmployeeStatus.EXITED,
        HrDateUtils.format(HrDateUtils.today().plusDays(daysFromToday)), null);
  }

  private void assertRefused(Employee before, Employee after) {
    EntitlementException e = assertThrows(EntitlementException.class,
        () -> guard.requireRoomFor(SHOP, before, after));
    assertEquals(ErrorCode.HR_STAFF_LIMIT_REACHED, e.getErrorCode());
    assertEquals(Map.of("staffLimit", 3, "staffCount", 3), e.getDetails());
  }

  @Test
  void theFourthStaffMemberIsRefused() {
    full();
    assertRefused(null, employee(EmployeeStatus.ACTIVE, null, null));
  }

  @Test
  void theThirdStaffMemberFits() {
    when(staffLimits.staffLimit(SHOP)).thenReturn(3);
    owner();
    when(mongoTemplate.count(any(Query.class), eq(Employee.class))).thenReturn(2L);

    guard.requireRoomFor(SHOP, null, employee(EmployeeStatus.ACTIVE, null, null));
  }

  @Test
  void theOwnersOwnRecordIsFree() {
    when(staffLimits.staffLimit(SHOP)).thenReturn(3);
    owner();

    guard.requireRoomFor(SHOP, null, employee(EmployeeStatus.ACTIVE, null, OWNER));

    verifyNoInteractions(mongoTemplate);
  }

  @Test
  void leavingTodayFreesThePlace() {
    // no longer staff, so even a full plan has nothing to check
    guard.requireRoomFor(SHOP, null, leaving(0));

    verifyNoInteractions(staffLimits, mongoTemplate);
  }

  @Test
  void aFutureLeavingDateStillCounts() {
    full();
    assertRefused(null, employee(EmployeeStatus.EXITED, "2099-01-01", null));
  }

  @Test
  void leavingTomorrowDoesNot() {
    full();
    assertRefused(null, leaving(1));
  }

  @Test
  void aSaveThatDoesNotRaiseTheCountReadsNothing() {
    Employee active = employee(EmployeeStatus.ACTIVE, null, "u1");

    guard.requireRoomFor(SHOP, active, employee(EmployeeStatus.ACTIVE, null, "u1"));
    guard.requireRoomFor(SHOP, active, leaving(0));

    verifyNoInteractions(staffLimits, shopOwners, mongoTemplate);
  }

  @Test
  void noLimitMeansNoCheck() {
    when(staffLimits.staffLimit(SHOP)).thenReturn(null);

    guard.requireRoomFor(SHOP, null, employee(EmployeeStatus.ACTIVE, null, null));

    verifyNoInteractions(shopOwners, mongoTemplate);
  }

  @Test
  void theCountLeavesOutTheOwnerAndThoseWhoHaveLeft() {
    owner();
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    when(mongoTemplate.count(any(Query.class), eq(Employee.class))).thenReturn(7L);

    assertEquals(7, guard.countedStaff(SHOP));

    verify(mongoTemplate).count(query.capture(), eq(Employee.class));
    assertEquals(new Document("shopId", SHOP)
        .append("userId", new Document("$ne", OWNER))
        .append("$or", List.of(
            new Document("status", EmployeeStatus.ACTIVE),
            new Document("status", EmployeeStatus.EXITED)
                .append("exitDate",
                    new Document("$gt", HrDateUtils.format(HrDateUtils.today()))))),
        query.getValue().getQueryObject());
  }

  @Test
  void aShopWithoutAnOwnerCountsEveryone() {
    when(shopOwners.ownersOf(List.of(SHOP))).thenReturn(Map.of());
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    when(mongoTemplate.count(any(Query.class), eq(Employee.class))).thenReturn(1L);

    guard.countedStaff(SHOP);

    verify(mongoTemplate).count(query.capture(), eq(Employee.class));
    assertEquals(false, query.getValue().getQueryObject().containsKey("userId"));
  }
}
