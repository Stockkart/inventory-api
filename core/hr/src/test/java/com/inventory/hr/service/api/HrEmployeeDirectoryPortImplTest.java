package com.inventory.hr.service.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.repository.EmployeeRepository;
import com.inventory.user.api.port.HrEmployeeDirectoryPort.LinkedEmployee;
import com.inventory.user.api.port.HrEmployeeDirectoryPort.ShopUserKey;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HrEmployeeDirectoryPortImplTest {

  @Mock private EmployeeRepository employeeRepository;
  @InjectMocks private HrEmployeeDirectoryPortImpl port;

  private static Employee employee(String shopId, String userId, String code, String designation) {
    Employee e = new Employee();
    e.setShopId(shopId);
    e.setUserId(userId);
    e.setCode(code);
    e.setDesignation(designation);
    return e;
  }

  @Test
  void linkedEmployeesKeyedByShopAndUser() {
    when(employeeRepository.findLinkedByShopIdIn(Set.of("S1", "S2"))).thenReturn(List.of(
        employee("S1", "u1", "EMP-001", "Cashier"),
        employee("S2", "u1", "EMP-007", null),
        employee("S2", null, "EMP-008", "Unlinked")));

    Map<ShopUserKey, LinkedEmployee> result = port.linkedEmployees(Set.of("S1", "S2"));

    assertEquals(2, result.size());
    assertEquals(new LinkedEmployee("EMP-001", "Cashier"), result.get(new ShopUserKey("S1", "u1")));
    assertEquals(new LinkedEmployee("EMP-007", null), result.get(new ShopUserKey("S2", "u1")));
  }

  @Test
  void duplicateLinkKeepsLowestCode() {
    when(employeeRepository.findLinkedByShopIdIn(Set.of("S1"))).thenReturn(List.of(
        employee("S1", "u1", "EMP-009", "B"),
        employee("S1", "u1", "EMP-002", "A")));

    Map<ShopUserKey, LinkedEmployee> result = port.linkedEmployees(Set.of("S1"));

    assertEquals(new LinkedEmployee("EMP-002", "A"), result.get(new ShopUserKey("S1", "u1")));
  }

  @Test
  void emptyOrNullInputReadsNothing() {
    assertTrue(port.linkedEmployees(null).isEmpty());
    assertTrue(port.linkedEmployees(Set.of()).isEmpty());
    verify(employeeRepository, never()).findLinkedByShopIdIn(org.mockito.ArgumentMatchers.anyCollection());
    assertNull(port.linkedEmployees(Set.of()).get(new ShopUserKey("S1", "u1")));
  }
}
