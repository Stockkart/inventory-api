package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.MisDocuments;
import com.inventory.hr.domain.model.enums.DayStatus;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.repository.PayrollRunRepository;
import com.inventory.hr.rest.dto.response.MonthRegisterResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Register helpers and the R12.5 permission rule. */
@ExtendWith(MockitoExtension.class)
class HrReportServiceTest {

  @Mock private HrPermissionGuard guard;
  @Mock private PayrollRunRepository runRepository;
  @Mock private MisDocuments misDocuments;
  @Mock private com.inventory.hr.domain.repository.PayrollLineRepository lineRepository;
  @Mock private org.springframework.data.mongodb.core.MongoTemplate mongoTemplate;
  @Mock private com.inventory.metrics.MetricsWrapper metrics;
  @org.mockito.Spy private HrQueryRunner queryRunner = new HrQueryRunner();
  @InjectMocks private HrReportService service;

  @Test
  void registerLettersMatchTheScreenLegend() {
    assertEquals("P", HrReportService.letter(new MonthRegisterResponse.Cell(DayStatus.PRESENT,
        null, null, null)));
    assertEquals("P*", HrReportService.letter(new MonthRegisterResponse.Cell(DayStatus.PRESENT,
        true, null, null)));
    assertEquals("L/2", HrReportService.letter(new MonthRegisterResponse.Cell(DayStatus.LEAVE,
        null, true, DayStatus.PRESENT)));
    assertEquals("Ho", HrReportService.letter(new MonthRegisterResponse.Cell(DayStatus.HOLIDAY,
        null, null, null)));
    assertEquals("-", HrReportService.letter(new MonthRegisterResponse.Cell(DayStatus.UNMARKED,
        null, null, null)));
    // a day after today is not unmarked yet: blank
    assertEquals("", HrReportService.letter(new MonthRegisterResponse.Cell(DayStatus.UNMARKED,
        null, null, null, true)));
    assertEquals("", HrReportService.letter(new MonthRegisterResponse.Cell(
        DayStatus.NOT_EMPLOYED, null, null, null)));
  }

  @Test
  void formatIsXlsxByDefaultOrPdf() {
    assertFalse(HrReportService.parseFormat(null));
    assertFalse(HrReportService.parseFormat("XLSX"));
    assertTrue(HrReportService.parseFormat("pdf"));
    assertThrows(ValidationException.class, () -> HrReportService.parseFormat("csv"));
  }

  @Test
  void theSalaryRegisterNeedsViewSalaries() {
    when(guard.require("u1", "s1", HrPermission.VIEW_SALARIES))
        .thenThrow(new BaseException(ErrorCode.ACCESS_DENIED, "no"));

    BaseException e = assertThrows(BaseException.class,
        () -> service.salaryRegister("u1", "s1", "r1", "xlsx"));

    assertEquals(ErrorCode.ACCESS_DENIED, e.getErrorCode());
    verify(runRepository, never()).findByShopIdAndId(any(), any());
    verify(misDocuments, never()).excel(any());
  }

  @Test
  void theExcelRegisterHasEveryDayEarningAndDeductionPlusABankTransferSheet() {
    com.inventory.hr.domain.model.PayrollRun run = new com.inventory.hr.domain.model.PayrollRun();
    run.setId("r1");
    run.setPeriod("2026-11");
    run.setFromDate("2026-11-01");
    run.setToDate("2026-11-30");
    run.setStatus(com.inventory.hr.domain.model.enums.PayrollRunStatus.FINALISED);
    when(runRepository.findByShopIdAndId("s1", "r1")).thenReturn(java.util.Optional.of(run));
    com.inventory.hr.domain.model.PayrollLine line = new com.inventory.hr.domain.model.PayrollLine();
    line.setEmployeeId("e1");
    com.inventory.hr.domain.model.PayrollLine.EmployeeSnapshot snap =
        new com.inventory.hr.domain.model.PayrollLine.EmployeeSnapshot();
    snap.setCode("EMP-001");
    snap.setName("Asha");
    snap.setPayType(com.inventory.hr.domain.model.enums.PayType.MONTHLY);
    snap.setRateAmount(new java.math.BigDecimal("15000"));
    line.setEmployeeSnapshot(snap);
    com.inventory.hr.domain.model.PayrollLine.DayCounts d =
        new com.inventory.hr.domain.model.PayrollLine.DayCounts();
    d.setEmployedDays(30);
    d.setPresent(new java.math.BigDecimal("24"));
    d.setAbsent(java.math.BigDecimal.ONE);
    d.setPaidDays(new java.math.BigDecimal("29"));
    d.setBasisDays(30);
    line.setDayCounts(d);
    line.setEarnings(new java.util.ArrayList<>(java.util.List.of(
        earning(com.inventory.hr.domain.model.enums.EarningKind.BASE, "14500"),
        earning(com.inventory.hr.domain.model.enums.EarningKind.BONUS, "500"),
        earning(com.inventory.hr.domain.model.enums.EarningKind.BONUS, "250"))));
    line.setGross(new java.math.BigDecimal("15250"));
    snap.setUan("100200300400");
    line.setDeductions(new java.util.ArrayList<>(java.util.List.of(
        new com.inventory.hr.domain.model.PayrollLine.DeductionItem(
            com.inventory.hr.domain.model.enums.DeductionKind.PF, "Provident fund (PF)",
            new java.math.BigDecimal("1740")),
        new com.inventory.hr.domain.model.PayrollLine.DeductionItem(
            com.inventory.hr.domain.model.enums.DeductionKind.OTHER, "Damage",
            new java.math.BigDecimal("100")))));
    line.setStatutory(new com.inventory.hr.domain.model.PayrollLine.Statutory(
        new java.math.BigDecimal("14500"), new java.math.BigDecimal("1740"),
        new java.math.BigDecimal("1208"), new java.math.BigDecimal("532"),
        java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO,
        java.math.BigDecimal.ZERO));
    line.setTotalDeductions(new java.math.BigDecimal("1840"));
    line.setNet(new java.math.BigDecimal("13410"));
    when(lineRepository.findByShopIdAndRunId("s1", "r1")).thenReturn(java.util.List.of(line));
    com.inventory.hr.domain.model.Employee e = new com.inventory.hr.domain.model.Employee();
    e.setId("e1");
    e.setPaymentMethod(com.inventory.hr.domain.model.enums.HrPaymentMethod.BANK);
    e.setBankAccountNumber("123456789012");
    e.setIfsc("SBIN0001234");
    when(mongoTemplate.find(any(org.springframework.data.mongodb.core.query.Query.class),
        org.mockito.ArgumentMatchers.eq(com.inventory.hr.domain.model.Employee.class)))
        .thenReturn(java.util.List.of(e));
    when(misDocuments.excel(any())).thenReturn(new byte[] {1});

    service.salaryRegister("u1", "s1", "r1", "xlsx");

    org.mockito.ArgumentCaptor<com.inventory.documentservice.api.MisTabularDocument> doc =
        org.mockito.ArgumentCaptor.forClass(com.inventory.documentservice.api.MisTabularDocument.class);
    verify(misDocuments).excel(doc.capture());
    var cols = doc.getValue().columns();
    var row = doc.getValue().rows().get(0);
    assertEquals(HrReportService.XLSX_COLUMNS, cols);
    assertEquals("Per month", row.get(cols.indexOf("Pay type")));
    assertEquals("29", row.get(cols.indexOf("Paid days")));
    assertEquals("1", row.get(cols.indexOf("Absent")));
    assertEquals("14500.00", row.get(cols.indexOf("Base pay")));
    // two bonus items add up in one column
    assertEquals("750.00", row.get(cols.indexOf("Bonus")));
    assertEquals("Bank", row.get(cols.indexOf("Pay by")));
    // PF columns, and other deductions without the PF in them
    assertEquals("100200300400", row.get(cols.indexOf("UAN")));
    assertEquals("14500.00", row.get(cols.indexOf("PF wages")));
    assertEquals("1740.00", row.get(cols.indexOf("PF (employee)")));
    assertEquals("100.00", row.get(cols.indexOf("Other deductions")));
    assertEquals("1208.00", row.get(cols.indexOf("Employer PF: pension (EPS)")));
    assertEquals("123456789012", row.get(cols.indexOf("Bank account")));
    // a totals row closes the table
    var totals = doc.getValue().rows().get(1);
    assertEquals("Total", totals.get(1));
    assertEquals("13410.00", totals.get(cols.indexOf("Net pay")));
    assertEquals("1740.00", totals.get(cols.indexOf("PF (employee)")));
    // not paid yet: on the transfer sheet
    assertEquals("Bank transfer", doc.getValue().secondarySheetTitle());
    assertEquals(java.util.List.of("EMP-001", "Asha", "Bank", "123456789012", "SBIN0001234", "",
        "13410.00"), doc.getValue().secondaryRows().get(0));
  }

  private static com.inventory.hr.domain.model.PayrollLine.EarningItem earning(
      com.inventory.hr.domain.model.enums.EarningKind kind, String amount) {
    com.inventory.hr.domain.model.PayrollLine.EarningItem i =
        new com.inventory.hr.domain.model.PayrollLine.EarningItem();
    i.setKind(kind);
    i.setAmount(new java.math.BigDecimal(amount));
    return i;
  }
}
