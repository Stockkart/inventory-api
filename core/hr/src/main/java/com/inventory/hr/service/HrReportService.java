package com.inventory.hr.service;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.MisDocuments;
import com.inventory.documentservice.api.MisKpi;
import com.inventory.documentservice.api.MisTabularDocument;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.PayrollRun;
import com.inventory.hr.domain.model.enums.DayStatus;
import com.inventory.hr.domain.model.enums.DeductionKind;
import com.inventory.hr.domain.model.enums.EarningKind;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.domain.model.enums.SalaryPaymentStatus;
import com.inventory.hr.domain.repository.PayrollLineRepository;
import com.inventory.hr.domain.repository.PayrollRunRepository;
import com.inventory.hr.rest.dto.response.LeaveBalanceRow;
import com.inventory.hr.rest.dto.response.MonthRegisterResponse;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.constants.HrMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.user.service.ShopServiceAdapter;
import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/**
 * HR registers (R5.12, R12.1, R12.2, R12.4, R12.5) through documentservice's neutral MIS
 * workbook / PDF builders; nothing is stored. Each report checks its permission first: the
 * salary register needs VIEW_SALARIES (R12.5), the attendance and leave lists VIEW_ATTENDANCE.
 * The controller methods run under the heavy-request limiter kind {@code HR}.
 */
@Service
public class HrReportService {

  private static final DateTimeFormatter GENERATED =
      DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.ENGLISH);

  @Autowired private HrPermissionGuard guard;

  @Autowired private AttendanceService attendanceService;

  @Autowired private LeaveBalanceService leaveBalanceService;

  @Autowired private PayrollRunRepository runRepository;

  @Autowired private PayrollLineRepository lineRepository;

  @Autowired private MisDocuments misDocuments;

  @Autowired(required = false) private ShopServiceAdapter shopServiceAdapter;

  @Autowired private HrQueryRunner queryRunner;

  @Autowired private MetricsWrapper metrics;

  @Autowired private MongoTemplate mongoTemplate;

  // ---- attendance --------------------------------------------------------------------------------

  /** {@code GET /attendance/month/export?period=} (VIEW_ATTENDANCE): the month register. */
  public HrFile monthExport(String userId, String shopId, String period) {
    guard.require(userId, shopId, HrPermission.VIEW_ATTENDANCE);
    MonthRegisterResponse register = attendanceService.monthRegister(userId, shopId, period, null);
    MisTabularDocument.MisTabularDocumentBuilder doc = base("Attendance register", shopId,
        PayslipService.periodLabel(register.getPeriod()));
    List<String> columns = new ArrayList<>(List.of("Code", "Name"));
    for (String date : register.getDates()) {
      columns.add(date.substring(8));
    }
    columns.addAll(List.of("Present", "Half days", "Absent", "Leave", "Week off", "Holiday",
        "Unmarked", "Late days"));
    doc.columns(columns);
    List<List<String>> table = new ArrayList<>();
    doc.rows(table);
    for (MonthRegisterResponse.Row row : register.getRows()) {
      List<String> cells = new ArrayList<>(List.of(text(row.getCode()), text(row.getName())));
      for (MonthRegisterResponse.Cell cell : row.getCells()) {
        cells.add(letter(cell));
      }
      MonthRegisterResponse.Totals t = row.getTotals();
      cells.addAll(List.of(number(t.getPresent()), String.valueOf(t.getHalfDays()),
          number(t.getAbsent()), number(t.getLeave()), number(t.getWeekOff()),
          number(t.getHoliday()), number(t.getUnmarked()), String.valueOf(t.getLateDays())));
      table.add(cells);
    }
    doc.kpis(new ArrayList<>(List.of(
        new MisKpi("Employees", String.valueOf(register.getRows().size())),
        new MisKpi("Key", "P present, A absent, H half day, L leave, W week off,"
            + " Ho holiday, - unmarked"))));
    MisTabularDocument report = doc.detailSheetTitle("Attendance").build();
    return file("month_xlsx", () -> misDocuments.excel(report),
        "attendance-" + register.getPeriod() + ".xlsx", HrFile.XLSX);
  }

  // ---- leave -------------------------------------------------------------------------------------

  /** {@code GET /leave-balances/export?year=} (VIEW_ATTENDANCE, R12.4). */
  public HrFile leaveBalancesExport(String userId, String shopId, String year) {
    guard.require(userId, shopId, HrPermission.VIEW_ATTENDANCE);
    List<LeaveBalanceRow> rows = queryRunner.read("leave_balances",
        () -> leaveBalanceService.rows(shopId, year, null));
    String leaveYear = rows.isEmpty() ? (year != null ? year : "") : rows.get(0).getLeaveYear();
    MisTabularDocument.MisTabularDocumentBuilder doc = base("Leave balances", shopId, "Leave year " + leaveYear);
    // one column group per leave type, in the order of the first row (all rows share it)
    Map<String, String> types = new LinkedHashMap<>();
    rows.stream().findFirst().ifPresent(r -> r.getBalances()
        .forEach(b -> types.put(b.getLeaveTypeId(), b.getLeaveTypeName())));
    List<String> columns = new ArrayList<>(List.of("Code", "Name"));
    types.values().forEach(name -> columns.addAll(List.of(name + " quota", name + " used",
        name + " available")));
    doc.columns(columns);
    List<List<String>> table = new ArrayList<>();
    doc.rows(table);
    for (LeaveBalanceRow row : rows) {
      List<String> cells = new ArrayList<>(List.of(text(row.getCode()), text(row.getName())));
      for (String typeId : types.keySet()) {
        LeaveBalanceRow.Balance b = row.getBalances().stream()
            .filter(x -> typeId.equals(x.getLeaveTypeId())).findFirst().orElse(null);
        cells.add(b == null || b.getQuota() == null ? "No limit" : number(b.getQuota()));
        cells.add(b == null ? "0" : number(b.getUsed()));
        cells.add(b == null || b.getAvailable() == null ? "No limit" : number(b.getAvailable()));
      }
      table.add(cells);
    }
    doc.kpis(new ArrayList<>(List.of(
        new MisKpi("Employees", String.valueOf(rows.size())))));
    MisTabularDocument report = doc.detailSheetTitle("Balances").build();
    return file("leave_balance_xlsx", () -> misDocuments.excel(report),
        "leave-balances-" + leaveYear + ".xlsx", HrFile.XLSX);
  }

  // ---- salary register -----------------------------------------------------------------------

  /**
   * {@code GET /payroll-runs/{runId}/register?format=xlsx|pdf} (VIEW_SALARIES, R12.2): one row
   * per employee with pay, deductions, net and payment state; any run status (a draft is marked
   * as such in the summary).
   */
  public HrFile salaryRegister(String userId, String shopId, String runId, String format) {
    guard.require(userId, shopId, HrPermission.VIEW_SALARIES);
    boolean pdf = parseFormat(format);
    record Loaded(PayrollRun run, List<PayrollLine> lines) {}
    Loaded loaded = queryRunner.read("salary_register", () -> {
      PayrollRun run = runRepository.findByShopIdAndId(shopId, runId)
          .orElseThrow(() -> new ResourceNotFoundException("PayrollRun", "id", runId));
      return new Loaded(run, lineRepository.findByShopIdAndRunId(shopId, runId));
    });
    PayrollRun run = loaded.run();
    List<PayrollLine> lines = new ArrayList<>(loaded.lines());
    lines.sort(Comparator.comparing(l -> l.getEmployeeSnapshot() != null
        ? String.valueOf(l.getEmployeeSnapshot().getCode()) : ""));
    String label = PayslipService.periodLabel(run.getPeriod(), run.getFromDate(),
        run.getToDate());
    // a salary month that is not the calendar month reads "Salary for 26 Sep – 25 Oct 2026"
    MisTabularDocument.MisTabularDocumentBuilder doc = base("Salary register", shopId,
        label.equals(PayslipService.periodLabel(run.getPeriod())) ? label : "Salary for " + label);
    // bank details for the Excel transfer sheet (VIEW_SALARIES: shown unmasked, as on screen)
    Map<String, Employee> employees = pdf ? Map.of() : employeesOf(shopId, lines);
    List<List<String>> table = new ArrayList<>();
    List<List<String>> transfers = new ArrayList<>();
    doc.rows(table);
    doc.columns(new ArrayList<>(pdf ? PDF_COLUMNS : XLSX_COLUMNS));
    BigDecimal gross = BigDecimal.ZERO;
    BigDecimal net = BigDecimal.ZERO;
    BigDecimal recoveredTotal = BigDecimal.ZERO;
    BigDecimal otherTotal = BigDecimal.ZERO;
    int paid = 0;
    for (PayrollLine l : lines) {
      PayrollLine.EmployeeSnapshot snap = l.getEmployeeSnapshot() != null
          ? l.getEmployeeSnapshot() : new PayrollLine.EmployeeSnapshot();
      BigDecimal recovered = HrAccountingPoster.recoveredOn(l);
      BigDecimal other = deduction(l, DeductionKind.OTHER);
      BigDecimal statutoryDeductions = deduction(l, DeductionKind.PF)
          .add(deduction(l, DeductionKind.ESI)).add(deduction(l, DeductionKind.PROFESSIONAL_TAX));
      PayrollLine.Statutory st = l.getStatutory() != null ? l.getStatutory()
          : new PayrollLine.Statutory();
      SalaryPaymentStatus status = l.getPaymentStatus() != null ? l.getPaymentStatus()
          : SalaryPaymentStatus.PENDING;
      String payment = status == SalaryPaymentStatus.PAID ? "Paid" : "Pending";
      if (pdf) {
        table.add(new ArrayList<>(List.of(text(snap.getCode()), text(snap.getName()),
            text(snap.getDesignation()),
            l.getDayCounts() != null ? number(l.getDayCounts().getPaidDays()) : "",
            money(l.getGross()), money(statutoryDeductions), money(recovered), money(other),
            money(l.getRounding()), money(l.getNet()), payment, text(l.getPaidAt()))));
      } else {
        Employee e = employees.get(l.getEmployeeId());
        PayrollLine.DayCounts d = l.getDayCounts() != null ? l.getDayCounts()
            : new PayrollLine.DayCounts();
        List<String> row = new ArrayList<>(List.of(text(snap.getCode()), text(snap.getName()),
            text(snap.getDesignation()), text(snap.getUan()), text(snap.getEsiNumber()),
            payTypeLabel(snap.getPayType()),
            money(snap.getRateAmount()),
            d.getEmployedDays() != null ? String.valueOf(d.getEmployedDays()) : "",
            number(d.getPresent()),
            d.getHalfDays() != null ? String.valueOf(d.getHalfDays()) : "",
            number(d.getPaidLeave()), number(d.getUnpaidLeave()), number(d.getAbsent()),
            number(d.getWeekOff()), number(d.getHoliday()), number(d.getOffDayWorked()),
            number(d.getPaidDays()),
            d.getBasisDays() != null ? String.valueOf(d.getBasisDays()) : ""));
        for (EarningKind kind : EARNING_COLUMNS) {
          row.add(money(earning(l, kind)));
        }
        row.addAll(List.of(money(l.getGross()), money(st.getPfWages()),
            money(deduction(l, DeductionKind.PF)), money(st.getEsiWages()),
            money(deduction(l, DeductionKind.ESI)),
            money(deduction(l, DeductionKind.PROFESSIONAL_TAX)), money(recovered), money(other),
            money(l.getRounding()), money(l.getNet()), money(st.getPfEmployerPension()),
            money(st.getPfEmployerFund()), money(st.getEsiEmployer()),
            e != null && e.getPaymentMethod() != null ? methodLabel(e.getPaymentMethod()) : "Cash",
            e != null ? text(e.getBankAccountNumber()) : "", e != null ? text(e.getIfsc()) : "",
            e != null ? text(e.getUpiId()) : "", payment, text(l.getPaidAt())));
        table.add(row);
        if (status != SalaryPaymentStatus.PAID && nz(l.getNet()).signum() > 0) {
          transfers.add(new ArrayList<>(List.of(text(snap.getCode()), text(snap.getName()),
              e != null && e.getPaymentMethod() != null ? methodLabel(e.getPaymentMethod())
                  : "Cash",
              e != null ? text(e.getBankAccountNumber()) : "", e != null ? text(e.getIfsc()) : "",
              e != null ? text(e.getUpiId()) : "", money(l.getNet()))));
        }
      }
      gross = gross.add(nz(l.getGross()));
      net = net.add(nz(l.getNet()));
      recoveredTotal = recoveredTotal.add(recovered);
      otherTotal = otherTotal.add(other);
      if (status == SalaryPaymentStatus.PAID) {
        paid++;
      }
    }
    if (!pdf && !lines.isEmpty()) {
      // totals under the money columns, so the sheet adds up without a formula
      List<String> totals = new ArrayList<>();
      for (int i = 0; i < XLSX_COLUMNS.size(); i++) {
        totals.add("");
      }
      totals.set(1, "Total");
      int firstEarning = XLSX_COLUMNS.indexOf("Base pay");
      for (int i = 0; i < EARNING_COLUMNS.size(); i++) {
        EarningKind kind = EARNING_COLUMNS.get(i);
        totals.set(firstEarning + i, money(lines.stream().map(l -> earning(l, kind))
            .reduce(BigDecimal.ZERO, BigDecimal::add)));
      }
      totals.set(XLSX_COLUMNS.indexOf("Gross"), money(gross));
      // statutory money columns: sums of the same cells
      for (String column : STATUTORY_COLUMNS) {
        int at = XLSX_COLUMNS.indexOf(column);
        BigDecimal sum = BigDecimal.ZERO;
        for (List<String> r : table) {
          String cell = r.get(at);
          sum = sum.add(cell.isEmpty() ? BigDecimal.ZERO : new BigDecimal(cell));
        }
        totals.set(at, money(sum));
      }
      totals.set(XLSX_COLUMNS.indexOf("Advance recovered"), money(recoveredTotal));
      totals.set(XLSX_COLUMNS.indexOf("Other deductions"), money(otherTotal));
      totals.set(XLSX_COLUMNS.indexOf("Net pay"), money(net));
      table.add(totals);
      doc.secondarySheetTitle("Bank transfer")
          .secondaryColumns(new ArrayList<>(List.of("Code", "Name", "Pay by", "Bank account",
              "IFSC", "UPI", "Net pay")))
          .secondaryRows(transfers);
    }
    doc.kpis(new ArrayList<>(List.of(
        new MisKpi("Status", run.getStatus() != null ? run.getStatus().name() : ""),
        new MisKpi("Employees", String.valueOf(lines.size())),
        new MisKpi("Gross pay", money(gross)),
        new MisKpi("Net pay", money(net)),
        new MisKpi("Paid", paid + " of " + lines.size()))));
    MisTabularDocument report = doc.detailSheetTitle("Salaries").build();
    String name = "salary-register-" + run.getPeriod() + (pdf ? ".pdf" : ".xlsx");
    return pdf
        ? file("salary_register_pdf", () -> misDocuments.pdf(report), name, HrFile.PDF)
        : file("salary_register_xlsx", () -> misDocuments.excel(report), name, HrFile.XLSX);
  }

  /** The PDF register: what fits on a page. */
  static final List<String> PDF_COLUMNS = List.of("Code", "Name", "Designation", "Paid days",
      "Gross", "PF, ESI, PT", "Advance recovered", "Other deductions", "Rounding", "Net pay",
      "Payment", "Paid on");

  /** The earnings, one column each, in this order. */
  static final List<EarningKind> EARNING_COLUMNS = List.of(EarningKind.BASE,
      EarningKind.BASIC, EarningKind.HRA, EarningKind.ALLOWANCE, EarningKind.SPECIAL_ALLOWANCE,
      EarningKind.OVERTIME, EarningKind.OFF_DAY_WORK, EarningKind.BONUS);

  /** The Excel register (payroll-cycle P5.1): days, each earning, each deduction, payment. */
  static final List<String> XLSX_COLUMNS = List.of("Code", "Name", "Designation", "UAN",
      "ESI number", "Pay type",
      "Rate", "Employed days", "Present", "Half days", "Paid leave", "Unpaid leave", "Absent",
      "Week off", "Holiday", "Off-day worked", "Paid days", "Per-day basis", "Base pay",
      "Basic", "HRA", "Allowances", "Special allowance", "Overtime", "Off-day work", "Bonus",
      "Gross", "PF wages", "PF (employee)", "ESI wages", "ESI (employee)", "Professional tax",
      "Advance recovered", "Other deductions", "Rounding", "Net pay",
      "Employer PF: pension (EPS)", "Employer PF: to PF account", "Employer ESI",
      "Pay by", "Bank account", "IFSC", "UPI", "Payment", "Paid on");

  /** Statutory money columns of the Excel register, totalled like the others (T5). */
  static final List<String> STATUTORY_COLUMNS = List.of("PF wages", "PF (employee)",
      "ESI wages", "ESI (employee)", "Professional tax", "Employer PF: pension (EPS)",
      "Employer PF: to PF account", "Employer ESI");

  private Map<String, Employee> employeesOf(String shopId, List<PayrollLine> lines) {
    List<String> ids = lines.stream().map(PayrollLine::getEmployeeId).filter(Objects::nonNull)
        .distinct().toList();
    if (ids.isEmpty()) {
      return Map.of();
    }
    Query q = Query.query(Criteria.where("shopId").is(shopId).and("_id").in(ids));
    q.fields().include("paymentMethod", "bankAccountNumber", "ifsc", "upiId");
    q.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    Map<String, Employee> out = new HashMap<>();
    for (Employee e : mongoTemplate.find(q, Employee.class)) {
      out.put(e.getId(), e);
    }
    return out;
  }

  /** The sum of the line's deductions of one kind. */
  private static BigDecimal deduction(PayrollLine l, DeductionKind kind) {
    if (l.getDeductions() == null) {
      return BigDecimal.ZERO;
    }
    return l.getDeductions().stream().filter(d -> d.getKind() == kind)
        .map(d -> nz(d.getAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  /** The sum of the line's earnings of one kind (bonus may be several items). */
  private static BigDecimal earning(PayrollLine l, EarningKind kind) {
    if (l.getEarnings() == null) {
      return BigDecimal.ZERO;
    }
    return l.getEarnings().stream().filter(e -> e.getKind() == kind)
        .map(e -> nz(e.getAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private static String payTypeLabel(PayType type) {
    if (type == null) {
      return "";
    }
    return switch (type) {
      case DAILY -> "Per day";
      case ANNUAL -> "Per year";
      default -> "Per month";
    };
  }

  private static String methodLabel(HrPaymentMethod method) {
    return switch (method) {
      case BANK -> "Bank";
      case UPI -> "UPI";
      default -> "Cash";
    };
  }

  // ---- helpers ---------------------------------------------------------------------------------

  /** The report header; each caller then sets the columns, rows, KPIs and sheet title. */
  private MisTabularDocument.MisTabularDocumentBuilder base(String title, String shopId,
      String periodLabel) {
    ShopServiceAdapter.ShopSummary shop = shopServiceAdapter != null
        ? shopServiceAdapter.getShopSummary(shopId) : null;
    return MisTabularDocument.builder()
        .title(title)
        .shopName(shop != null && shop.getName() != null ? shop.getName() : "")
        .periodLabel(periodLabel)
        .generatedAtLabel(GENERATED.format(ZonedDateTime.now(HrDateUtils.ZONE)));
  }

  private HrFile file(String operation, Supplier<byte[]> build, String name, String type) {
    long started = System.nanoTime();
    byte[] bytes = build.get();
    double seconds = (System.nanoTime() - started) / 1_000_000_000.0;
    metrics.increment(HrMetricsConstants.DOCUMENTS_TOTAL, 1,
        "module", HrMetricsConstants.MODULE, "operation", operation);
    metrics.increment(HrMetricsConstants.DOCUMENTS_SECONDS_TOTAL, seconds,
        "module", HrMetricsConstants.MODULE, "operation", operation);
    return new HrFile(name, type, bytes);
  }

  /** {@code xlsx} (default) or {@code pdf}; true = pdf. */
  static boolean parseFormat(String format) {
    if (format == null || format.isBlank() || "xlsx".equalsIgnoreCase(format.trim())) {
      return false;
    }
    if ("pdf".equalsIgnoreCase(format.trim())) {
      return true;
    }
    throw new ValidationException("format must be xlsx or pdf");
  }

  /**
   * Register letters (as the UI legend): P A H L W Ho, "-" unmarked, blank not employed or a day
   * after today that is not marked yet.
   */
  static String letter(MonthRegisterResponse.Cell cell) {
    DayStatus s = cell.getStatus();
    if (s == null) {
      return "";
    }
    String letter = switch (s) {
      case PRESENT -> "P";
      case ABSENT -> "A";
      case HALF_DAY -> "H";
      case LEAVE -> Boolean.TRUE.equals(cell.getHalfDayLeave()) ? "L/2" : "L";
      case WEEK_OFF -> "W";
      case HOLIDAY -> "Ho";
      case UNMARKED -> Boolean.TRUE.equals(cell.getFuture()) ? "" : "-";
      case NOT_EMPLOYED -> "";
    };
    return Boolean.TRUE.equals(cell.getLate()) ? letter + "*" : letter;
  }

  private static String number(BigDecimal value) {
    return value == null ? "" : value.stripTrailingZeros().toPlainString();
  }

  private static String money(BigDecimal value) {
    return value == null ? "" : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
  }

  private static BigDecimal nz(BigDecimal value) {
    return value != null ? value : BigDecimal.ZERO;
  }

  private static String text(String value) {
    return value != null ? value : "";
  }
}
