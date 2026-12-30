package com.inventory.hr.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.service.WorkDates;
import com.inventory.hr.service.payroll.SalaryStructures;
import com.inventory.common.util.PhoneNumbers;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.rest.dto.request.AddSalaryRevisionRequest;
import com.inventory.hr.rest.dto.request.SaveEmployeeRequest;
import com.inventory.hr.rest.dto.request.ShiftChangeRequest;
import com.inventory.hr.utils.HrDateUtils;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Employee input checks. Messages never repeat an account number, IFSC or UPI id, because
 * validation messages are logged.
 */
@Component
public class EmployeeValidator {

  public static final Pattern IFSC = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");
  public static final Pattern UPI = Pattern.compile("^[\\w.\\-]{2,}@[a-zA-Z]{2,}$");
  static final Pattern ACCOUNT = Pattern.compile("^[0-9]{6,18}$");
  static final Pattern PHONE = Pattern.compile("^\\+?[0-9][0-9 \\-]{5,18}$");
  static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
  static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9\\-_/]{0,19}$");
  static final int MAX_NAME = 100;
  /** Shortest name a worker may set for themselves, after trimming (worker-app R1.2, R8.2). */
  static final int SELF_NAME_MIN = 2;
  static final int MAX_DESIGNATION = 50;
  static final BigDecimal MAX_AMOUNT = new BigDecimal("10000000");

  /**
   * Fields of a create or update. Pay fields are checked only on create when sent (later changes
   * go through salary revisions); payment details whenever they are sent.
   */
  public void validate(SaveEmployeeRequest request, boolean creating) {
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    if (!StringUtils.hasText(request.getName())) {
      throw new ValidationException("Employee name is required");
    }
    if (request.getName().trim().length() > MAX_NAME) {
      throw new ValidationException("Employee name may have at most " + MAX_NAME + " characters");
    }
    if (StringUtils.hasText(request.getPhone()) && !PHONE.matcher(request.getPhone().trim()).matches()) {
      throw new ValidationException("Phone must be a phone number");
    }
    if (StringUtils.hasText(request.getEmail()) && !EMAIL.matcher(request.getEmail().trim()).matches()) {
      throw new ValidationException("Email must be an email address");
    }
    if (StringUtils.hasText(request.getDesignation())
        && request.getDesignation().trim().length() > MAX_DESIGNATION) {
      throw new ValidationException(
          "Designation may have at most " + MAX_DESIGNATION + " characters");
    }
    if (StringUtils.hasText(request.getCode())) {
      if (!CODE.matcher(request.getCode().trim()).matches()) {
        throw new ValidationException(
            "Employee code may have up to 20 letters, digits, '-', '_' or '/'");
      }
    } else if (!creating) {
      throw new ValidationException("Employee code is required");
    }
    if (!StringUtils.hasText(request.getJoinDate())) {
      throw new ValidationException("Join date is required");
    }
    if (!HrDateUtils.isDate(request.getJoinDate())) {
      throw new ValidationException("Join date must be a date like 2025-04-01");
    }
    validateHours(request.getWorkStart(), request.getWorkEnd());
    validateBreakOverride(request.getBreakStart(), request.getBreakMinutes(),
        request.getBreakBufferMinutes());
    if (creating && (request.getPayType() != null || request.getSalaryAmount() != null)) {
      validatePay(request.getPayType(), request.getSalaryAmount());
      if (request.getSalaryEffectiveFrom() != null
          && !HrDateUtils.isPeriod(request.getSalaryEffectiveFrom())) {
        throw new ValidationException("Salary start month must look like 2025-04");
      }
    }
    validatePaymentDetails(request);
  }

  /** At most this many employees per shift change (employee-shifts D7). */
  public static final int MAX_SHIFT_CHANGE_EMPLOYEES = 200;

  /** 1–200 employee ids and a start date (employee-shifts S2.2). The shift is checked by the caller. */
  public void validateShiftChange(ShiftChangeRequest request) {
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    if (request.getEmployeeIds() == null || request.getEmployeeIds().isEmpty()) {
      throw new ValidationException("Choose at least one employee");
    }
    if (request.getEmployeeIds().size() > MAX_SHIFT_CHANGE_EMPLOYEES) {
      throw new ValidationException("Choose at most " + MAX_SHIFT_CHANGE_EMPLOYEES
          + " employees at a time");
    }
    if (request.getEmployeeIds().stream().anyMatch(id -> !StringUtils.hasText(id))) {
      throw new ValidationException("Employee ids cannot be blank");
    }
    if (!HrDateUtils.isDate(request.getFrom())) {
      throw new ValidationException("The start date must be a date like 2025-04-01");
    }
  }

  public void validateRevision(AddSalaryRevisionRequest request) {
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    if (!HrDateUtils.isPeriod(request.getEffectiveFrom())) {
      throw new ValidationException("Salary start month must look like 2025-04");
    }
    validatePay(request.getPayType(), request.getAmount());
    if (request.getStructure() != null) {
      if (request.getPayType() == PayType.DAILY) {
        throw new ValidationException("A daily wage is paid as one amount, without a structure");
      }
      SalaryStructures.validate(request.getStructure());
      if (SalaryStructures.fullMonth(request.getStructure(), SalaryStructures.monthlyRate(
          request.getPayType(), request.getAmount())) == null) {
        throw new ValidationException(
            "Basic, HRA and the allowances come to more than the month's salary");
      }
    }
  }

  /**
   * A worker's own edit of name and phone (worker-app R8.2) under the sign-up rules of R1.2: the
   * name is 2–100 characters after trimming Unicode whitespace ({@link String#strip}, as {@code
   * AuthValidator.validateName} does on the account side) and the phone is an Indian mobile under
   * {@link PhoneNumbers#normalise}, the same rule the account side applies, so the account and the
   * employee can never disagree on what is valid or on what is stored (Property 1, Property 19).
   *
   * @return the trimmed name and the 10-digit phone to store
   */
  public SelfDetails validateSelfDetails(String name, String phone) {
    String trimmed = name == null ? "" : name.strip();
    if (trimmed.length() < SELF_NAME_MIN || trimmed.length() > MAX_NAME) {
      throw new ValidationException("Name must be between " + SELF_NAME_MIN + " and " + MAX_NAME
          + " characters");
    }
    String normalised = PhoneNumbers.normalise(phone)
        .orElseThrow(() -> new ValidationException("Enter a 10-digit mobile number."));
    return new SelfDetails(trimmed, normalised);
  }

  /** The values a self edit stores, already normalised. */
  public record SelfDetails(String name, String phone) {}

  /** Exit date is required and may not be before the join date. */
  public void validateExit(String exitDate, String joinDate) {
    LocalDate exit = HrDateUtils.parseDate(exitDate);
    if (exit == null) {
      throw new ValidationException("Exit date must be a date like 2025-04-30");
    }
    LocalDate join = HrDateUtils.parseDate(joinDate);
    if (join != null && exit.isBefore(join)) {
      throw new ValidationException("Exit date cannot be before the join date");
    }
  }

  private static void validatePay(Object payType, BigDecimal amount) {
    if (payType == null) {
      throw new ValidationException(
          "Pay type is required (monthly salary, daily wage or yearly CTC)");
    }
    if (amount == null || amount.signum() <= 0 || amount.compareTo(MAX_AMOUNT) > 0
        || amount.stripTrailingZeros().scale() > 2) {
      throw new ValidationException("Salary must be more than 0, in rupees and paise");
    }
  }

  private static void validateHours(String start, String end) {
    if (start == null && end == null) {
      return;
    }
    if (!HrDateUtils.isTime(start) || !HrDateUtils.isTime(end)) {
      throw new ValidationException("Own working hours need both a start and an end like 09:00");
    }
    LocalTime from = HrDateUtils.parseTime(start);
    LocalTime to = HrDateUtils.parseTime(end);
    if (to.isBefore(from)) {
      // night hours (employee-shifts D9, S6.1): the end is on the next morning, at most 16 h
      if (WorkDates.minuteOf(to) + WorkDates.DAY_MINUTES - WorkDates.minuteOf(from)
          > WorkDates.MAX_HOURS_MINUTES) {
        throw new ValidationException("Own working hours may be at most 16 hours long");
      }
      return;
    }
    if (!from.isBefore(to)) {
      throw new ValidationException("Work start and work end must differ");
    }
  }

  /**
   * Own break (team-app-fixes R14.1): each field is optional and a missing one is the shop's, so
   * only the formats and ranges are checked here.
   */
  static void validateBreakOverride(String start, Integer minutes, Integer buffer) {
    if (start != null && !HrDateUtils.isTime(start)) {
      throw new ValidationException("Own break start must be a time like 13:00");
    }
    if (minutes != null && (minutes < HrSettingsValidator.MIN_BREAK_MINUTES
        || minutes > HrSettingsValidator.MAX_BREAK_MINUTES)) {
      throw new ValidationException("Own break length must be between "
          + HrSettingsValidator.MIN_BREAK_MINUTES + " and "
          + HrSettingsValidator.MAX_BREAK_MINUTES + " minutes");
    }
    if (buffer != null && (buffer < 0 || buffer > HrSettingsValidator.MAX_BREAK_BUFFER_MINUTES)) {
      throw new ValidationException("Own break buffer must be between 0 and "
          + HrSettingsValidator.MAX_BREAK_BUFFER_MINUTES + " minutes");
    }
  }

  private static void validatePaymentDetails(SaveEmployeeRequest request) {
    if (StringUtils.hasText(request.getBankAccountNumber())
        && !ACCOUNT.matcher(request.getBankAccountNumber().trim()).matches()) {
      throw new ValidationException("Bank account number must have 6 to 18 digits");
    }
    if (StringUtils.hasText(request.getIfsc())
        && !IFSC.matcher(request.getIfsc().trim().toUpperCase()).matches()) {
      throw new ValidationException("IFSC must have 11 characters like ABCD0123456");
    }
    if (StringUtils.hasText(request.getUpiId())
        && !UPI.matcher(request.getUpiId().trim()).matches()) {
      throw new ValidationException("UPI ID must look like name@bank");
    }
    if (request.getPaymentMethod() == HrPaymentMethod.BANK
        && (!StringUtils.hasText(request.getBankAccountNumber())
            || !StringUtils.hasText(request.getIfsc()))) {
      throw new ValidationException("Bank payment needs the account number and IFSC");
    }
    if (request.getPaymentMethod() == HrPaymentMethod.UPI
        && !StringUtils.hasText(request.getUpiId())) {
      throw new ValidationException("UPI payment needs the UPI ID");
    }
    validateStatutory(request.getStatutory());
  }

  /** UAN: 12 digits; ESI number: 10 or 17 digits. Spaces and dashes are allowed (statutory T1). */
  static void validateStatutory(com.inventory.hr.domain.model.Employee.Statutory s) {
    if (s == null) {
      return;
    }
    if (StringUtils.hasText(s.getUan()) && !s.getUan().replaceAll("[\\s-]", "")
        .matches("\\d{12}")) {
      throw new ValidationException("UAN must have 12 digits");
    }
    if (StringUtils.hasText(s.getEsiNumber()) && !s.getEsiNumber().replaceAll("[\\s-]", "")
        .matches("\\d{10}|\\d{17}")) {
      throw new ValidationException("ESI number must have 10 or 17 digits");
    }
  }
}
