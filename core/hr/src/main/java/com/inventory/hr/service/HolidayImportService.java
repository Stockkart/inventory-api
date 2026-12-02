package com.inventory.hr.service;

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
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.PayCycle;
import com.inventory.hr.utils.constants.HrMetricsConstants;
import com.inventory.hr.validation.HolidayValidator;
import com.inventory.metrics.MetricsWrapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row.MissingCellPolicy;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

/**
 * Holidays from an Excel file (hr-improvements R1): a template to fill in, a preview of an
 * uploaded file (nothing saved), and a bulk save of the preview's New rows. Every step needs
 * MANAGE_SETTINGS, like adding one holiday.
 *
 * <p>The upload is untrusted: its size is checked before it is parsed, only {@code .xlsx} is
 * read (POI's zip-bomb guard stays at its default), only the first sheet's first two columns are
 * looked at, at most {@link #MAX_ROWS} holiday rows are accepted, and nothing from the file is
 * logged. The bulk save validates every row again, since its body need not come from a preview.
 */
@Slf4j
@Service
public class HolidayImportService {

  static final long MAX_FILE_BYTES = 1024 * 1024;
  static final int MAX_ROWS = 200;
  static final String SHEET = "Holidays";

  static final String PROBLEM_DATE =
      "Date not readable. Write it like 26-01-2026, or use an Excel date";
  static final String PROBLEM_NAME = "Name is missing";
  static final String PROBLEM_NAME_LONG =
      "Name may have at most " + HolidayValidator.MAX_NAME + " characters";
  static final String PROBLEM_YEAR = "Year must be between 2000 and 2100";
  static final String PROBLEM_TWICE = "This date is in the file more than once";
  static final String PROBLEM_LOCKED = "Payroll for this month is finalised. Reopen payroll first";

  /** Text dates people write: 26-01-2026, 26/1/2026, 2026-01-26, 26-Jan-2026, 26 Jan 2026. */
  private static final List<DateTimeFormatter> TEXT_DATES = List.of(
      formatter("d-M-uuuu"), formatter("d/M/uuuu"), formatter("d.M.uuuu"),
      formatter("uuuu-M-d"), formatter("d-MMM-uuuu"), formatter("d MMM uuuu"),
      formatter("d-MMMM-uuuu"), formatter("d MMMM uuuu"));

  @Autowired private HrPermissionGuard guard;

  @Autowired private HolidayValidator validator;

  @Autowired private HolidayRepository holidayRepository;

  @Autowired private HolidayService holidayService;

  @Autowired private PeriodLockService periodLockService;

  @Autowired private MetricsWrapper metrics;

  /** {@code GET /hr/holidays/template?year=}: Date and Name, with three fixed examples (D2). */
  public HrFile template(String userId, String shopId, Integer year) {
    guard.require(userId, shopId, HrPermission.MANAGE_SETTINGS);
    validator.validateYear(year);
    int y = year != null ? year : HrDateUtils.today().getYear();
    return new HrFile("holidays-" + y + ".xlsx", HrFile.XLSX, templateBytes(y));
  }

  static byte[] templateBytes(int year) {
    try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Sheet sheet = wb.createSheet(SHEET);
      Font bold = wb.createFont();
      bold.setBold(true);
      CellStyle header = wb.createCellStyle();
      header.setFont(bold);
      CellStyle date = wb.createCellStyle();
      date.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("dd-mm-yyyy"));
      org.apache.poi.ss.usermodel.Row head = sheet.createRow(0);
      head.createCell(0).setCellValue("Date");
      head.createCell(1).setCellValue("Name");
      head.getCell(0).setCellStyle(header);
      head.getCell(1).setCellStyle(header);
      String[][] examples = {
          {"01-26", "Republic Day"}, {"08-15", "Independence Day"}, {"10-02", "Gandhi Jayanti"}};
      for (int i = 0; i < examples.length; i++) {
        org.apache.poi.ss.usermodel.Row r = sheet.createRow(i + 1);
        Cell d = r.createCell(0);
        d.setCellValue(LocalDate.parse(year + "-" + examples[i][0]));
        d.setCellStyle(date);
        r.createCell(1).setCellValue(examples[i][1]);
      }
      // the date column also formats rows the user adds below the examples
      sheet.setDefaultColumnStyle(0, date);
      sheet.setColumnWidth(0, 14 * 256);
      sheet.setColumnWidth(1, 36 * 256);
      sheet.createFreezePane(0, 1);
      wb.write(out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new IllegalStateException("Could not build the holiday template", e);
    }
  }

  /** {@code POST /hr/holidays/import/preview}: reads the file and says what would happen. */
  public HolidayImportPreviewResponse preview(String userId, String shopId, MultipartFile file) {
    guard.require(userId, shopId, HrPermission.MANAGE_SETTINGS);
    if (file == null || file.isEmpty()) {
      throw new ValidationException("Choose an Excel file to upload");
    }
    if (file.getSize() > MAX_FILE_BYTES) {
      throw new ValidationException("The file is larger than 1 MB. Keep only the Date and Name "
          + "columns and try again");
    }
    String name = file.getOriginalFilename();
    if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
      throw new ValidationException("Upload an Excel file (.xlsx). Download the template to start");
    }
    List<Row> rows;
    try (InputStream in = file.getInputStream()) {
      rows = readRows(in);
    } catch (IOException | RuntimeException e) {
      if (e instanceof ValidationException v) {
        throw v;
      }
      // never log the file's content; the class name is enough to tell corrupt from unsupported
      log.info("Holiday import for shop {} could not read the file: {}", shopId,
          e.getClass().getSimpleName());
      throw new ValidationException("This file could not be read as Excel (.xlsx). Download the "
          + "template and fill it in");
    }
    classify(shopId, rows);
    count(rows);
    return new HolidayImportPreviewResponse(rows);
  }

  /**
   * Rows of the first sheet: column A the date, column B the name. A first row whose column A
   * says "Date" is the header; empty rows are skipped. Dates and names are checked here; the
   * shop's existing holidays and locks are checked by {@link #classify}.
   */
  static List<Row> readRows(InputStream in) throws IOException {
    List<Row> rows = new ArrayList<>();
    try (Workbook wb = new XSSFWorkbook(in)) {
      if (wb.getNumberOfSheets() == 0) {
        return rows;
      }
      Sheet sheet = wb.getSheetAt(0);
      Map<String, Integer> firstRowOfDate = new HashMap<>();
      for (int i = sheet.getFirstRowNum(); i <= sheet.getLastRowNum() && i >= 0; i++) {
        org.apache.poi.ss.usermodel.Row r = sheet.getRow(i);
        if (r == null) {
          continue;
        }
        Cell dateCell = r.getCell(0, MissingCellPolicy.RETURN_BLANK_AS_NULL);
        Cell nameCell = r.getCell(1, MissingCellPolicy.RETURN_BLANK_AS_NULL);
        String dateText = text(dateCell);
        String nameText = text(nameCell);
        if (dateText.isEmpty() && nameText.isEmpty()) {
          continue;
        }
        if (rows.isEmpty() && firstRowOfDate.isEmpty() && "date".equalsIgnoreCase(dateText)) {
          continue;
        }
        if (rows.size() >= MAX_ROWS) {
          throw new ValidationException("The file has more than " + MAX_ROWS
              + " holidays. Split it into smaller files");
        }
        LocalDate date = date(dateCell);
        String problem = null;
        if (date == null) {
          problem = PROBLEM_DATE;
        } else if (date.getYear() < 2000 || date.getYear() > 2100) {
          problem = PROBLEM_YEAR;
        } else if (nameText.isEmpty()) {
          problem = PROBLEM_NAME;
        } else if (nameText.length() > HolidayValidator.MAX_NAME) {
          problem = PROBLEM_NAME_LONG;
        }
        String iso = date != null ? HrDateUtils.format(date) : null;
        if (problem == null && firstRowOfDate.putIfAbsent(iso, i + 1) != null) {
          problem = PROBLEM_TWICE;
        }
        rows.add(new Row(i + 1, iso, nameText.isEmpty() ? null : nameText,
            problem == null ? Status.NEW : Status.PROBLEM, problem));
      }
    }
    return rows;
  }

  /** New rows that are already holidays become EXISTS; rows in a locked month become PROBLEM. */
  private void classify(String shopId, List<Row> rows) {
    List<Row> fresh = rows.stream().filter(r -> r.getStatus() == Status.NEW).toList();
    if (fresh.isEmpty()) {
      return;
    }
    Set<String> dates = fresh.stream().map(Row::getDate).collect(Collectors.toSet());
    Set<String> existing = holidayRepository.findByShopIdAndDateIn(shopId, dates).stream()
        .map(Holiday::getDate).collect(Collectors.toSet());
    int startDay = periodLockService.startDay(shopId);
    Set<String> locked = periodLockService.lockedPeriods(shopId,
        dates.stream().map(d -> PayCycle.periodOf(d, startDay)).collect(Collectors.toSet()));
    for (Row r : fresh) {
      if (existing.contains(r.getDate())) {
        r.setStatus(Status.EXISTS);
      } else if (locked.contains(PayCycle.periodOf(r.getDate(), startDay))) {
        r.setStatus(Status.PROBLEM);
        r.setProblem(PROBLEM_LOCKED);
      }
    }
  }

  /**
   * {@code POST /hr/holidays/bulk}: adds every date that is not a holiday yet and skips the rest.
   * Any invalid row (or a locked month, or the same date twice) refuses the whole request before
   * anything is written, naming the row.
   */
  public BulkHolidaysResponse bulkCreate(String userId, String shopId,
      BulkHolidaysRequest request) {
    guard.require(userId, shopId, HrPermission.MANAGE_SETTINGS);
    List<SaveHolidayRequest> holidays = request != null ? request.getHolidays() : null;
    if (holidays == null || holidays.isEmpty()) {
      throw new ValidationException("Send at least one holiday");
    }
    if (holidays.size() > MAX_ROWS) {
      throw new ValidationException("Send at most " + MAX_ROWS + " holidays at a time");
    }
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < holidays.size(); i++) {
      SaveHolidayRequest h = holidays.get(i);
      try {
        validator.validate(h);
      } catch (ValidationException e) {
        throw new ValidationException("Holiday " + (i + 1) + ": " + e.getMessage());
      }
      if (!seen.add(h.getDate())) {
        throw new ValidationException("Holiday " + (i + 1) + ": " + h.getDate()
            + " is in the list more than once");
      }
    }
    int startDay = periodLockService.startDay(shopId);
    Set<String> periods = holidays.stream()
        .map(h -> PayCycle.periodOf(h.getDate(), startDay))
        .collect(Collectors.toCollection(LinkedHashSet::new));
    periodLockService.assertOpen(shopId, periods);
    int added = 0;
    for (SaveHolidayRequest h : holidays) {
      if (holidayService.insertIfNew(shopId, userId, h)) {
        added++;
      }
    }
    int skipped = holidays.size() - added;
    metrics.increment(HrMetricsConstants.HOLIDAY_IMPORT_ROWS_TOTAL, added, "module",
        HrMetricsConstants.MODULE, "result", "added");
    metrics.increment(HrMetricsConstants.HOLIDAY_IMPORT_ROWS_TOTAL, skipped, "module",
        HrMetricsConstants.MODULE, "result", "skipped");
    return new BulkHolidaysResponse(added, skipped);
  }

  private void count(List<Row> rows) {
    Map<Status, Long> byStatus = rows.stream()
        .collect(Collectors.groupingBy(Row::getStatus, Collectors.counting()));
    for (Status s : Status.values()) {
      metrics.increment(HrMetricsConstants.HOLIDAY_IMPORT_ROWS_TOTAL,
          byStatus.getOrDefault(s, 0L), "module", HrMetricsConstants.MODULE, "result",
          s.name().toLowerCase(Locale.ROOT));
    }
  }

  /** A real Excel date, or text in one of {@link #TEXT_DATES}; null when neither. */
  static LocalDate date(Cell cell) {
    if (cell == null) {
      return null;
    }
    CellType type = cell.getCellType() == CellType.FORMULA
        ? cell.getCachedFormulaResultType() : cell.getCellType();
    if (type == CellType.NUMERIC) {
      // a number without a date format is still read as an Excel date serial: pasting often
      // clears the format
      if (!DateUtil.isValidExcelDate(cell.getNumericCellValue())) {
        return null;
      }
      LocalDateTime value = DateUtil.getLocalDateTime(cell.getNumericCellValue());
      return value != null ? value.toLocalDate() : null;
    }
    if (type == CellType.STRING) {
      return parseText(cell.getStringCellValue());
    }
    return null;
  }

  static LocalDate parseText(String raw) {
    if (!StringUtils.hasText(raw)) {
      return null;
    }
    String s = raw.trim();
    for (DateTimeFormatter f : TEXT_DATES) {
      try {
        return LocalDate.parse(s, f);
      } catch (DateTimeParseException ignored) {
        // try the next way of writing it
      }
    }
    return null;
  }

  private static String text(Cell cell) {
    if (cell == null) {
      return "";
    }
    CellType type = cell.getCellType() == CellType.FORMULA
        ? cell.getCachedFormulaResultType() : cell.getCellType();
    return switch (type) {
      case STRING -> cell.getStringCellValue().trim();
      case NUMERIC -> String.valueOf(cell.getNumericCellValue());
      case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
      default -> "";
    };
  }

  private static DateTimeFormatter formatter(String pattern) {
    return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern)
        .toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);
  }
}
