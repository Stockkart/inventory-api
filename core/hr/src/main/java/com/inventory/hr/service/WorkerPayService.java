package com.inventory.hr.service;

import com.inventory.common.exception.BaseException;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.Advance;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.LeaveType;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.PayrollRun;
import com.inventory.hr.domain.model.SalaryStructure;
import com.inventory.hr.domain.model.enums.AdvanceStatus;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.domain.model.enums.PayrollRunStatus;
import com.inventory.hr.domain.model.enums.SalaryPaymentStatus;
import com.inventory.hr.domain.repository.PayrollRunRepository;
import com.inventory.hr.rest.dto.request.PayQueryRequest;
import com.inventory.hr.rest.dto.response.AdvanceStatementResponse;
import com.inventory.hr.rest.dto.response.MyPayslipResponse;
import com.inventory.hr.rest.dto.response.WorkerPayResponse;
import com.inventory.hr.rest.dto.response.WorkerPayslipResponse;
import com.inventory.hr.service.payroll.PayrollCalculator;
import com.inventory.hr.service.payroll.PayrollInput;
import com.inventory.hr.service.payroll.SalaryStructures;
import com.inventory.hr.service.payroll.StatutoryCalculator;
import com.inventory.hr.utils.HrDateUtils;
import com.inventory.hr.utils.HrMoneyUtils;
import com.inventory.hr.utils.PayCycle;
import com.inventory.hr.utils.SalaryRevisionUtils;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * "My pay" in the Stockkart Team app (team-app-pay): the caller's own payslips, salary, advance,
 * days so far this salary month, and a note to the payroll people about the month under review.
 * Everything is for the caller's linked ACTIVE employee; the shop comes from that link, never
 * from the request.
 */
@Service
public class WorkerPayService {

  /** A note to the payroll people (A6.2). */
  static final int MAX_NOTE = 300;
  /** "Something wrong?" notes a worker may send a day (A6.2). */
  static final int QUERIES_PER_DAY = 5;

  private static final DateTimeFormatter DAY_MONTH =
      DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

  @Autowired private WorkerPairingService workerPairingService;

  @Autowired private HrSettingsService settingsService;

  @Autowired private PayslipService payslipService;

  @Autowired private AdvanceService advanceService;

  @Autowired private PayrollInputReader inputReader;

  @Autowired private PayrollRunRepository runRepository;

  @Autowired private HrNotificationService notificationService;

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private HrQueryRunner queryRunner;

  // ---- payslips (A2) ---------------------------------------------------------------------------

  /** The caller's finalised months, newest first. */
  public List<MyPayslipResponse> payslips(String userId) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return payslipService.ownPayslips(mine.getShopId(), userId);
  }

  /** One finalised payslip of the caller; 404 for anyone else's or a draft. */
  public WorkerPayslipResponse payslip(String userId, String lineId) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return toPayslip(payslipService.ownLine(mine.getShopId(), userId, lineId));
  }

  public HrFile payslipPdf(String userId, String lineId) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    return payslipService.ownPayslip(mine.getShopId(), userId, lineId);
  }

  static WorkerPayslipResponse toPayslip(PayrollLine l) {
    WorkerPayslipResponse r = new WorkerPayslipResponse();
    PayrollLine.EmployeeSnapshot snap = l.getEmployeeSnapshot() != null
        ? l.getEmployeeSnapshot() : new PayrollLine.EmployeeSnapshot();
    PayCycle.Range cycle = PayCycle.stored(l.getPeriod(), l.getFromDate(), l.getToDate());
    r.setLineId(l.getId());
    r.setPeriod(l.getPeriod());
    r.setFromDate(cycle.fromText());
    r.setToDate(cycle.toText());
    r.setPayType(snap.getPayType());
    r.setRateAmount(snap.getRateAmount());
    r.setDayCounts(l.getDayCounts());
    r.setEarnings(l.getEarnings());
    r.setDeductions(l.getDeductions());
    r.setStatutory(l.getStatutory());
    r.setGross(l.getGross());
    r.setTotalDeductions(l.getTotalDeductions());
    r.setRounding(l.getRounding());
    r.setNet(l.getNet());
    r.setAdvanceOutstandingAfter(l.getAdvanceOutstandingAfter());
    r.setPaymentStatus(l.getPaymentStatus() != null ? l.getPaymentStatus()
        : SalaryPaymentStatus.PENDING);
    r.setPaidAt(l.getPaidAt());
    r.setPaymentMethod(l.getPaymentStatus() == SalaryPaymentStatus.PAID
        ? l.getPaymentMethod() : null);
    r.setUan(snap.getUan());
    r.setEsiNumber(snap.getEsiNumber());
    return r;
  }

  // ---- salary, advance, month so far, review (A4–A6.1) ------------------------------------------

  public WorkerPayResponse pay(String userId) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    String shopId = mine.getShopId();
    HrSettings settings = settingsService.effectiveSettings(shopId);
    LocalDate today = HrDateUtils.today();
    int startDay = PayCycle.startDay(settings);
    YearMonth current = PayCycle.periodOf(today, startDay);
    PayCycle.Range cycle = PayCycle.range(current, startDay);

    WorkerPayResponse r = new WorkerPayResponse();
    StatutoryCalculator.Context st = StatutoryCalculator.context(settings, mine, cycle.to());
    String period = HrDateUtils.format(current.atDay(1)).substring(0, 7);
    Employee.SalaryRevision revision =
        SalaryRevisionUtils.revisionFor(mine.getSalaryRevisions(), period);
    boolean esi = st.esi() && PayrollCalculator.esiCovers(mine, settings, st, revision,
        cycle.to());
    r.setSalary(salary(revision, settings, st, esi));
    Employee.Statutory ids = mine.getStatutory();
    r.setStatutory(new WorkerPayResponse.Statutory(st.pf(), esi, st.ptState() != null,
        ids != null ? ids.getUan() : null, ids != null ? ids.getEsiNumber() : null));
    r.setAdvance(advance(shopId, mine));
    r.setMonth(month(shopId, current, mine, period, cycle));
    r.setReview(review(shopId, settings, mine, current, today));
    return r;
  }

  /** The salary in force, its whole month and the split (A4.1); null when none is set. */
  static WorkerPayResponse.Salary salary(Employee.SalaryRevision revision, HrSettings settings,
      StatutoryCalculator.Context st, boolean esi) {
    if (revision == null || revision.getAmount() == null) {
      return null;
    }
    PayType type = revision.getPayType() != null ? revision.getPayType() : PayType.MONTHLY;
    WorkerPayResponse.Salary s = new WorkerPayResponse.Salary();
    s.setPayType(type);
    s.setAmount(revision.getAmount());
    s.setEffectiveFrom(revision.getEffectiveFrom());
    BigDecimal monthly = PayrollCalculator.monthRate(revision, settings, st, esi);
    s.setMonthly(monthly);
    SalaryStructure structure = SalaryStructures.effective(type, revision.getStructure(),
        settings.getSalaryStructure());
    List<PayrollLine.EarningItem> parts = structure != null
        ? SalaryStructures.split(structure, monthly, monthly) : null;
    if (parts != null) {
      for (PayrollLine.EarningItem p : parts) {
        s.getSplit().add(new WorkerPayResponse.Part(p.getLabel(), p.getAmount()));
      }
    }
    return s;
  }

  /** Still owed, the monthly cut of the advances still owed, and the statement; null if none. */
  private WorkerPayResponse.Advance advance(String shopId, Employee mine) {
    AdvanceStatementResponse statement = advanceService.statementOf(shopId, mine);
    if (statement.getRows() == null || statement.getRows().isEmpty()) {
      return null;
    }
    Map<String, BigDecimal> owed = new HashMap<>();
    for (AdvanceStatementResponse.Row row : statement.getRows()) {
      if (row.getAdvanceId() == null || row.isCancelled()) {
        continue;
      }
      BigDecimal sign = row.getKind() == AdvanceStatementResponse.Kind.GIVEN
          ? BigDecimal.ONE : BigDecimal.ONE.negate();
      owed.merge(row.getAdvanceId(), HrMoneyUtils.nz(row.getAmount()).multiply(sign),
          BigDecimal::add);
    }
    BigDecimal monthly = BigDecimal.ZERO;
    List<String> stillOwed = owed.entrySet().stream().filter(e -> e.getValue().signum() > 0)
        .map(Map.Entry::getKey).toList();
    if (!stillOwed.isEmpty()) {
      Query q = Query.query(Criteria.where("shopId").is(shopId).and("_id").in(stillOwed)
          .and("status").is(AdvanceStatus.ACTIVE));
      q.fields().include("monthlyDeduction");
      q.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      for (Advance a : queryRunner.read("worker_pay_advances",
          () -> mongoTemplate.find(q, Advance.class))) {
        BigDecimal cut = HrMoneyUtils.nz(a.getMonthlyDeduction());
        monthly = monthly.add(cut.min(owed.getOrDefault(a.getId(), BigDecimal.ZERO)));
      }
    }
    WorkerPayResponse.Advance out = new WorkerPayResponse.Advance();
    out.setOutstanding(statement.getOutstanding());
    out.setMonthlyDeduction(monthly);
    out.setRows(statement.getRows());
    return out;
  }

  /**
   * Days of the current salary month up to today, as payroll will count them (A5.1), and the
   * dates behind the counts (team-app-fixes R11); null when the worker has no input this month.
   */
  private WorkerPayResponse.Month month(String shopId, YearMonth month, Employee mine,
      String period, PayCycle.Range cycle) {
    PayrollInputReader.Snapshot snapshot = inputReader.read(shopId, month, null, List.of(),
        Set.of(mine.getId()), false);
    List<PayrollInput.EmployeeInput> inputs = snapshot.input().employees();
    if (inputs.isEmpty()) {
      return new WorkerPayResponse.Month(period, cycle.fromText(), cycle.toText(), null, null);
    }
    PayrollCalculator.Result result = PayrollCalculator.calculate(snapshot.input(), inputs.get(0));
    return new WorkerPayResponse.Month(period, cycle.fromText(), cycle.toText(),
        result.line().getDayCounts(), dates(shopId, result.dates()));
  }

  /** The calculator's dates with each leave date's type named (one read of the type names). */
  private WorkerPayResponse.Dates dates(String shopId, PayrollCalculator.DayDates d) {
    Map<String, String> names = new HashMap<>();
    Set<String> typeIds = new TreeSet<>();
    for (PayrollCalculator.LeaveDate l : d.leave()) {
      if (l.leaveTypeId() != null) {
        typeIds.add(l.leaveTypeId());
      }
    }
    if (!typeIds.isEmpty()) {
      Query q = Query.query(Criteria.where("shopId").is(shopId).and("_id").in(typeIds));
      q.fields().include("name");
      q.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      for (LeaveType t : queryRunner.read("worker_pay_leave_types",
          () -> mongoTemplate.find(q, LeaveType.class))) {
        names.put(t.getId(), t.getName());
      }
    }
    List<WorkerPayResponse.LeaveDate> leave = new ArrayList<>();
    for (PayrollCalculator.LeaveDate l : d.leave()) {
      leave.add(new WorkerPayResponse.LeaveDate(l.date(), names.get(l.leaveTypeId()), l.paid(),
          l.half()));
    }
    return new WorkerPayResponse.Dates(new ArrayList<>(d.absent()), leave,
        new ArrayList<>(d.halfDay()), new ArrayList<>(d.unmarked()));
  }

  /**
   * Last salary month while it is closed and not finalised (A6.1), for a shop that runs payroll
   * here and a worker employed in it; null otherwise.
   */
  private WorkerPayResponse.Review review(String shopId, HrSettings settings, Employee mine,
      YearMonth current, LocalDate today) {
    YearMonth last = current.minusMonths(1);
    String period = HrDateUtils.format(last.atDay(1)).substring(0, 7);
    PayCycle.Range range = PayCycle.range(last, PayCycle.startDay(settings));
    if (!employedIn(mine, range)) {
      return null;
    }
    PayrollRun run = queryRunner.read("worker_pay_review",
        () -> runRepository.findByShopIdAndPeriod(shopId, period).orElse(null));
    if (run == null) {
      // a shop that has never run payroll here gets no review prompts (like PayrollCycleJob)
      Query any = Query.query(Criteria.where("shopId").is(shopId));
      any.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      if (!queryRunner.read("worker_pay_review_any",
          () -> mongoTemplate.exists(any, PayrollRun.class))) {
        return null;
      }
    } else if (run.getStatus() == PayrollRunStatus.FINALISED) {
      return null;
    }
    return new WorkerPayResponse.Review(period, range.fromText(), range.toText(),
        HrDateUtils.format(range.to().plusDays(PayCycle.reviewDays(settings))));
  }

  private static boolean employedIn(Employee e, PayCycle.Range range) {
    String join = HrDateUtils.effectiveJoinDateText(e);
    return (join == null || join.compareTo(range.toText()) <= 0)
        && (e.getExitDate() == null || e.getExitDate().compareTo(range.fromText()) >= 0);
  }

  // ---- something wrong (A6.2) ------------------------------------------------------------------

  /** A note to the RUN_PAYROLL holders about the month under review. */
  public void query(String userId, PayQueryRequest request) {
    if (request == null) {
      throw new ValidationException("Write what looks wrong");
    }
    String note = request.getNote() != null ? request.getNote().trim() : "";
    if (note.isEmpty() || note.length() > MAX_NOTE) {
      throw new ValidationException("Write what looks wrong in 1 to " + MAX_NOTE + " characters");
    }
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    String shopId = mine.getShopId();
    HrSettings settings = settingsService.effectiveSettings(shopId);
    LocalDate today = HrDateUtils.today();
    YearMonth current = PayCycle.periodOf(today, PayCycle.startDay(settings));
    WorkerPayResponse.Review review = review(shopId, settings, mine, current, today);
    if (review == null || !review.getPeriod().equals(request.getPeriod())) {
      throw new BaseException(ErrorCode.HR_RUN_STATE_CONFLICT,
          "This month is not being reviewed now. Ask the person who runs payroll");
    }
    String dateText = null;
    if (StringUtils.hasText(request.getDate())) {
      LocalDate date = HrDateUtils.parseDate(request.getDate().trim());
      if (date == null || request.getDate().trim().compareTo(review.getFromDate()) < 0
          || request.getDate().trim().compareTo(review.getToDate()) > 0) {
        throw new ValidationException("The day must be in the month under review");
      }
      dateText = date.format(DAY_MONTH);
    }
    long sent = notificationService.payQueriesSince(shopId, userId,
        Instant.now().minus(Duration.ofDays(1)));
    if (sent >= QUERIES_PER_DAY) {
      throw new BaseException(ErrorCode.HR_TOO_MANY_ATTEMPTS,
          "You have sent " + QUERIES_PER_DAY + " notes today. Try again tomorrow");
    }
    String text = mine.getName() + " about " + PeriodLockService.monthLabel(review.getPeriod())
        + (dateText != null ? " (" + dateText + ")" : "") + ": " + note;
    notificationService.notifyPayQuery(shopId, userId, text);
  }
}
