package com.inventory.hr.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.rest.dto.response.PayrollLineResponse;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** The line response carries the statutory block and the frozen ids (payroll statutory T5). */
class HrPayrollMapperStatutoryTest {

  private final HrPayrollMapper mapper = new HrPayrollMapperImpl();

  @Test
  void theStatutoryBlockAndIdsReachTheResponse() {
    PayrollLine line = new PayrollLine();
    line.setPeriod("2026-11");
    PayrollLine.EmployeeSnapshot snap = new PayrollLine.EmployeeSnapshot();
    snap.setUan("100200300400");
    line.setEmployeeSnapshot(snap);
    line.setStatutory(new PayrollLine.Statutory(new BigDecimal("18000"),
        new BigDecimal("2160"), new BigDecimal("1499"), new BigDecimal("661"),
        new BigDecimal("18000"), new BigDecimal("135"), new BigDecimal("585"), BigDecimal.ZERO));

    PayrollLineResponse r = mapper.toResponse(line);

    assertEquals(0, new BigDecimal("1499").compareTo(r.getStatutory().getPfEmployerPension()));
    assertEquals("100200300400", r.getEmployeeSnapshot().getUan());
    PayrollLine plain = new PayrollLine();
    plain.setPeriod("2026-11");
    assertNull(mapper.toResponse(plain).getStatutory());
  }
}
