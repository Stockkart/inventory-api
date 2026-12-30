package com.inventory.hr.service.api;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.hr.api.port.PlanFeaturePort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.user.api.port.StaffNamesPort;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** {@link StaffNamesPort} from the shop's employees, for a plan with either HR feature. */
@Component
public class StaffNamesPortImpl implements StaffNamesPort {

  private final EmployeeRepository employeeRepository;
  private final PlanFeaturePort planFeaturePort;

  public StaffNamesPortImpl(EmployeeRepository employeeRepository, PlanFeaturePort planFeaturePort) {
    this.employeeRepository = employeeRepository;
    this.planFeaturePort = planFeaturePort;
  }

  @Override
  public List<String> activeNames(String shopId) {
    if (!planFeaturePort.allows(shopId, PlanFeature.SALARY)
        && !planFeaturePort.allows(shopId, PlanFeature.BIOMETRIC_ATTENDANCE)) {
      return List.of();
    }
    return employeeRepository.findNamesByShopIdAndStatus(shopId, EmployeeStatus.ACTIVE).stream()
        .map(Employee::getName)
        .filter(StringUtils::hasText)
        .map(String::trim)
        .distinct()
        .sorted(String.CASE_INSENSITIVE_ORDER)
        .toList();
  }
}
