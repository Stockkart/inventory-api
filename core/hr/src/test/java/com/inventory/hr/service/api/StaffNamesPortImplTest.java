package com.inventory.hr.service.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.hr.api.port.PlanFeaturePort;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.repository.EmployeeRepository;
import java.util.List;
import org.junit.jupiter.api.Test;

class StaffNamesPortImplTest {

  private final EmployeeRepository employees = mock(EmployeeRepository.class);
  private final PlanFeaturePort plan = mock(PlanFeaturePort.class);
  private final StaffNamesPortImpl port = new StaffNamesPortImpl(employees, plan);

  @Test
  void activeNamesAreSortedForAPlanWithEitherHrFeature() {
    when(plan.allows("S1", PlanFeature.SALARY)).thenReturn(false);
    when(plan.allows("S1", PlanFeature.BIOMETRIC_ATTENDANCE)).thenReturn(true);
    when(employees.findNamesByShopIdAndStatus("S1", EmployeeStatus.ACTIVE))
        .thenReturn(List.of(named("ravi "), named("Asha"), named(null), named("ravi")));

    assertEquals(List.of("Asha", "ravi"), port.activeNames("S1"));
  }

  @Test
  void aPlanWithoutHrReadsNoEmployees() {
    when(plan.allows(any(), any())).thenReturn(false);

    assertEquals(List.of(), port.activeNames("S1"));
    verifyNoInteractions(employees);
  }

  private static Employee named(String name) {
    Employee e = new Employee();
    e.setName(name);
    return e;
  }
}
