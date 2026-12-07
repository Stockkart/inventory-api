package com.inventory.hr.service.api;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.user.api.port.HrEmployeeDirectoryPort;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * {@link HrEmployeeDirectoryPort} for the admin Users audit page: code and designation of the
 * employee each login is linked to, in one projected query. HR sits above user and implements
 * user's port here (module-boundaries B6).
 */
@Component
public class HrEmployeeDirectoryPortImpl implements HrEmployeeDirectoryPort {

  private static final Comparator<String> NULLS_LAST = Comparator.nullsLast(Comparator.naturalOrder());

  private final EmployeeRepository employeeRepository;

  public HrEmployeeDirectoryPortImpl(EmployeeRepository employeeRepository) {
    this.employeeRepository = employeeRepository;
  }

  @Override
  public Map<ShopUserKey, LinkedEmployee> linkedEmployees(Collection<String> shopIds) {
    Map<ShopUserKey, LinkedEmployee> result = new HashMap<>();
    if (shopIds == null || shopIds.isEmpty()) {
      return result;
    }
    List<Employee> employees = employeeRepository.findLinkedByShopIdIn(shopIds);
    for (Employee employee : employees) {
      if (employee.getUserId() == null) {
        continue;
      }
      ShopUserKey key = new ShopUserKey(employee.getShopId(), employee.getUserId());
      LinkedEmployee existing = result.get(key);
      // two employees of one shop linking the same login: keep the lowest code, deterministically
      if (existing == null || NULLS_LAST.compare(employee.getCode(), existing.code()) < 0) {
        result.put(key, new LinkedEmployee(employee.getCode(), employee.getDesignation()));
      }
    }
    return result;
  }
}
