package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.EntitlementException;
import com.inventory.hr.api.StaffHeadcount;
import com.inventory.hr.api.port.StaffLimitPort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.user.api.ShopOwners;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * Holds a shop to the staff its plan pays for. An employee counts when ACTIVE, or EXITED with a
 * leaving date after today; the owner's own linked record never does. Only a save that newly makes
 * someone count is refused, so a shop already over its limit can still edit and mark people left.
 */
@Service
public class StaffLimitGuard implements StaffHeadcount {

  @Autowired private StaffLimitPort staffLimits;

  @Autowired private ShopOwners shopOwners;

  @Autowired private MongoTemplate mongoTemplate;

  /**
   * Call before saving. {@code before} is the stored state, null for a new employee; only status,
   * leaving date and login are read from either.
   *
   * <p>shortcut: two saves at the same moment can pass together, like the 1,000 cap; add a counter
   * if abused
   *
   * @throws EntitlementException {@code HR_STAFF_LIMIT_REACHED} when the plan is full
   */
  public void requireRoomFor(String shopId, Employee before, Employee after) {
    // a save that cannot raise the count reads nothing
    if (!isStaff(after) || before != null && isStaff(before)
        && Objects.equals(before.getUserId(), after.getUserId())) {
      return;
    }
    Integer limit = staffLimits.staffLimit(shopId);
    if (limit == null) {
      return;
    }
    String owner = ownerOf(shopId);
    if (!counts(after, owner) || before != null && counts(before, owner)) {
      return;
    }
    int staff = count(shopId, owner);
    if (staff >= limit) {
      throw new EntitlementException(ErrorCode.HR_STAFF_LIMIT_REACHED,
          String.format(ErrorCode.HR_STAFF_LIMIT_REACHED.getMessage(), limit),
          Map.of("staffLimit", limit, "staffCount", staff));
    }
  }

  @Override
  public int countedStaff(String shopId) {
    return count(shopId, ownerOf(shopId));
  }

  /** {@link #isStaff} as one count query, without the owner's record. */
  private int count(String shopId, String owner) {
    Criteria criteria = Criteria.where("shopId").is(shopId);
    if (owner != null) {
      criteria.and("userId").ne(owner);
    }
    criteria.orOperator(
        Criteria.where("status").is(EmployeeStatus.ACTIVE),
        Criteria.where("status").is(EmployeeStatus.EXITED)
            .and("exitDate").gt(HrDateUtils.format(HrDateUtils.today())));
    return (int) mongoTemplate.count(Query.query(criteria), Employee.class);
  }

  private String ownerOf(String shopId) {
    ShopOwners.ShopOwner owner = shopOwners.ownersOf(List.of(shopId)).get(shopId);
    return owner != null ? owner.userId() : null;
  }

  private static boolean counts(Employee employee, String owner) {
    return isStaff(employee) && (owner == null || !owner.equals(employee.getUserId()));
  }

  private static boolean isStaff(Employee employee) {
    if (employee.getStatus() == EmployeeStatus.ACTIVE) {
      return true;
    }
    LocalDate exit = HrDateUtils.parseDate(employee.getExitDate());
    return exit != null && exit.isAfter(HrDateUtils.today());
  }
}
