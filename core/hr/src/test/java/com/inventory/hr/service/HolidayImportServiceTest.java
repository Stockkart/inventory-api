package com.inventory.hr.service;

import static com.inventory.hr.HrTestFixtures.SHOP;
import static com.inventory.hr.HrTestFixtures.USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.Holiday;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.repository.HolidayRepository;
import com.inventory.hr.rest.dto.request.BulkHolidaysRequest;
import com.inventory.hr.rest.dto.request.SaveHolidayRequest;
import com.inventory.hr.rest.dto.response.BulkHolidaysResponse;
import com.inventory.hr.rest.dto.response.HolidayImportPreviewResponse;
import com.inventory.hr.rest.dto.response.HolidayImportPreviewResponse.Row;
import com.inventory.hr.rest.dto.response.HolidayImportPreviewResponse.Status;
import com.inventory.hr.validation.HolidayValidator;
import com.inventory.metrics.MetricsWrapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

@ExtendWith(MockitoExtension.class)
class HolidayImportServiceTest {

  @Mock private HrPermissionGuard guard;
  @Spy private HolidayValidator validator = new HolidayValidator();
  @Mock private HolidayRepository holidayRepository;
  @Mock private HolidayService holidayService;
  @Mock private PeriodLockService periodLockService;
  @Mock private MetricsWrapper metrics;
  @InjectMocks private HolidayImportService service;

  /** A sheet whose cells are given as Object: String, LocalDate (date cell), Double, or null. */
  private static byte[] xlsx(Object[]... rows) throws IOException {
    try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Sheet sheet = wb.createSheet("Holidays");
      for (int i = 0; i < rows.length; i++) {
        org.apache.poi.ss.usermodel.Row r = sheet.createRow(i);
        for (int c = 0; c < rows[i].length; c++) {
          Object v = rows[i][c];
          if (v instanceof String s) {
            r.createCell(c).setCellValue(s);
          } else if (v instanceof LocalDate d) {
            r.createCell(c).setCellValue(d);
          } else if (v instanceof Double n) {
            r.createCell(c).setCellValue(n);
          }
        }
      }
      wb.write(out);
      return out.toByteArray();
    }
  }

  private static MockMultipartFile file(byte[] bytes) {
    return new MockMultipartFile("file", "holidays.xlsx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
  }

  private static SaveHolidayRequest holiday(String date, String name) {
    SaveHolidayRequest r = new SaveHolidayRequest();
    r.setDate(date);
    r.setName(name);
    return r;
  }

  @Test
  void theTemplateHasAHeaderAndTheThreeFixedHolidaysOfTheYear() throws IOException {
    List<Row> rows = HolidayImportService.readRows(
        new ByteArrayInputStream(HolidayImportService.templateBytes(2027)));

    assertEquals(3, rows.size());
    assertEquals("2027-01-26", rows.get(0).getDate());
    assertEquals("Republic Day", rows.get(0).getName());
    assertEquals("2027-08-15", rows.get(1).getDate());
    assertEquals("2027-10-02", rows.get(2).getDate());
    assertEquals(2, rows.get(0).getRow(), "Excel row numbers, header = 1");
  }

  @Test
  void textDatesAreReadInTheUsualIndianWaysAndNothingElse() {
    LocalDate rd = LocalDate.of(2026, 1, 26);
    for (String s : List.of("26-01-2026", "26/1/2026", "26.01.2026", "2026-01-26", "26-Jan-2026",
        "26 jan 2026", "26 January 2026", " 26-01-2026 ")) {
      assertEquals(rd, HolidayImportService.parseText(s), s);
    }
    for (String s : List.of("31-02-2026", "01-26-2026", "26-01-26", "Diwali", "")) {
      assertNull(HolidayImportService.parseText(s), s);
    }
  }

  @Test
  void eachRowGetsAStatusAndEmptyRowsAreIgnored() throws IOException {
    when(holidayRepository.findByShopIdAndDateIn(eq(SHOP), anyCollection()))
        .thenReturn(List.of(existing("2026-08-15")));
    when(periodLockService.startDay(SHOP)).thenReturn(1);
    when(periodLockService.lockedPeriods(eq(SHOP), anyCollection())).thenReturn(Set.of("2026-03"));
    byte[] bytes = xlsx(
        new Object[] {"Date", "Name"},
        new Object[] {LocalDate.of(2026, 1, 26), "Republic Day"},
        new Object[] {"15-08-2026", "Independence Day"},
        new Object[] {null, null},
        new Object[] {"14/03/2026", "Holi"},
        new Object[] {"someday", "Diwali"},
        new Object[] {"02-10-2026", ""},
        new Object[] {"26-01-2026", "Again"},
        new Object[] {46381.0, "Christmas"});

    HolidayImportPreviewResponse preview = service.preview(USER, SHOP, file(bytes));

    List<Row> rows = preview.getRows();
    assertEquals(7, rows.size());
    assertEquals(Status.NEW, rows.get(0).getStatus());
    assertEquals(Status.EXISTS, rows.get(1).getStatus());
    assertEquals(Status.PROBLEM, rows.get(2).getStatus());
    assertEquals(HolidayImportService.PROBLEM_LOCKED, rows.get(2).getProblem());
    assertEquals(HolidayImportService.PROBLEM_DATE, rows.get(3).getProblem());
    assertNull(rows.get(3).getDate());
    assertEquals(HolidayImportService.PROBLEM_NAME, rows.get(4).getProblem());
    assertEquals(HolidayImportService.PROBLEM_TWICE, rows.get(5).getProblem());
    assertEquals(8, rows.get(5).getRow());
    // a plain number is an Excel date serial (formatting lost by pasting): 46381 = 2026-12-25
    assertEquals("2026-12-25", rows.get(6).getDate());
    assertEquals(Status.NEW, rows.get(6).getStatus());
    verify(guard).require(USER, SHOP, HrPermission.MANAGE_SETTINGS);
  }

  @Test
  void tooBigNotXlsxCorruptOrTooManyRowsIsRefused() throws IOException {
    byte[] big = new byte[(int) HolidayImportService.MAX_FILE_BYTES + 1];
    assertThrows(ValidationException.class, () -> service.preview(USER, SHOP, file(big)));
    MockMultipartFile csv = new MockMultipartFile("file", "holidays.csv", "text/csv",
        "26-01-2026,Republic Day".getBytes());
    assertThrows(ValidationException.class, () -> service.preview(USER, SHOP, csv));
    assertThrows(ValidationException.class,
        () -> service.preview(USER, SHOP, file("not a zip".getBytes())));

    Object[][] rows = new Object[HolidayImportService.MAX_ROWS + 1][];
    for (int i = 0; i < rows.length; i++) {
      rows[i] = new Object[] {LocalDate.of(2026, 1, 1).plusDays(i), "Day " + i};
    }
    ValidationException e = assertThrows(ValidationException.class,
        () -> service.preview(USER, SHOP, file(xlsx(rows))));
    assertTrue(e.getMessage().contains("more than 200"));
    verify(holidayRepository, never()).findByShopIdAndDateIn(anyString(), anyCollection());
  }

  @Test
  void bulkAddsNewDatesAndCountsTheOnesAlreadyThere() {
    when(periodLockService.startDay(SHOP)).thenReturn(1);
    when(holidayService.insertIfNew(eq(SHOP), eq(USER), any())).thenReturn(true, false, true);
    BulkHolidaysRequest request = new BulkHolidaysRequest();
    request.setHolidays(List.of(holiday("2026-01-26", "Republic Day"),
        holiday("2026-08-15", "Independence Day"), holiday("2026-10-02", "Gandhi Jayanti")));

    BulkHolidaysResponse response = service.bulkCreate(USER, SHOP, request);

    assertEquals(2, response.getAdded());
    assertEquals(1, response.getSkipped());
  }

  @Test
  void bulkRefusesTheWholeListForOneBadRowOrALockedMonth() {
    BulkHolidaysRequest request = new BulkHolidaysRequest();
    request.setHolidays(List.of(holiday("2026-01-26", "Republic Day"), holiday("26-01", "X")));
    ValidationException e = assertThrows(ValidationException.class,
        () -> service.bulkCreate(USER, SHOP, request));
    assertTrue(e.getMessage().startsWith("Holiday 2: "));

    request.setHolidays(List.of(holiday("2026-01-26", "A"), holiday("2026-01-26", "B")));
    assertThrows(ValidationException.class, () -> service.bulkCreate(USER, SHOP, request));

    request.setHolidays(List.of(holiday("2026-01-26", "Republic Day")));
    when(periodLockService.startDay(SHOP)).thenReturn(1);
    doThrow(new BaseException(ErrorCode.HR_PERIOD_LOCKED, "locked"))
        .when(periodLockService).assertOpen(eq(SHOP), anyCollection());
    assertThrows(BaseException.class, () -> service.bulkCreate(USER, SHOP, request));

    List<SaveHolidayRequest> many = new ArrayList<>();
    for (int i = 0; i <= HolidayImportService.MAX_ROWS; i++) {
      many.add(holiday(LocalDate.of(2026, 1, 1).plusDays(i).toString(), "D"));
    }
    request.setHolidays(many);
    assertThrows(ValidationException.class, () -> service.bulkCreate(USER, SHOP, request));
    verify(holidayService, never()).insertIfNew(anyString(), anyString(), any());
  }

  private static Holiday existing(String date) {
    Holiday h = new Holiday();
    h.setShopId(SHOP);
    h.setDate(date);
    h.setName("Old name");
    return h;
  }
}
