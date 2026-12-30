package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.domain.model.enums.PayType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A person who works at one shop (R4), with or without a login. Unique {@code (shopId, code)}
 * and, for linked rows, {@code (shopId, userId)}. Contact, pay and payment details are left out of
 * {@code toString} so a stray log line never carries them.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_employees")
public class Employee {

  @Id private String id;
  private String shopId;
  /** Unique in the shop; auto {@code EMP-001}, editable. */
  private String code;
  private String name;
  /** null = not given. */
  @ToString.Exclude private String phone;
  /** null = not given (needed for "Email payslip"). */
  @ToString.Exclude private String email;
  /** null = not given. */
  private String designation;
  /** Linked login; null = not linked. */
  private String userId;
  /** yyyy-MM-dd; null = treated as the first day of time. */
  private String joinDate;
  private EmployeeStatus status;
  /** yyyy-MM-dd; null = not exited. Required when EXITED. */
  private String exitDate;
  /**
   * When the linked WORKER account's membership was ended for this exit (worker-app R5.2, design
   * DD14); null = not yet ended, or no WORKER membership to end. Set once by {@code WorkerExitJob}
   * or the exit save.
   */
  private Instant membershipEndedAt;
  /**
   * When a manager asked this worker for their profile details (worker-app R8.7); null = never
   * asked. The only KYC-related field in this version (R8.9).
   */
  private Instant profileRequestedAt;
  /** HH:mm; null = use the shop's hours (R4.4). */
  private String workStart;
  /** HH:mm; null = use the shop's hours (R4.4). */
  private String workEnd;
  /** HH:mm; null = the shop's break start (team-app-fixes R14.1). */
  private String breakStart;
  /** 5–180; null = the shop's break length. */
  private Integer breakMinutes;
  /** 0–60; null = the shop's buffer. */
  private Integer breakBufferMinutes;
  /**
   * Left out of Away alerts (away-alerts L2.2): field or delivery staff whose phone is not
   * watched while checked in. null = false.
   */
  private Boolean awayAlertsExempt;
  /**
   * Pay over time; the amount for period P is the latest entry with {@code effectiveFrom <= P}.
   * Empty = no pay set yet (only a user with VIEW_SALARIES may set it).
   */
  @ToString.Exclude private List<SalaryRevision> salaryRevisions = new ArrayList<>();
  /** null = CASH. */
  @ToString.Exclude private HrPaymentMethod paymentMethod;
  /** PII: masked without VIEW_SALARIES and in lists, never logged or audited. */
  @ToString.Exclude private String bankAccountNumber;
  /** PII: hidden without VIEW_SALARIES, never logged or audited. */
  @ToString.Exclude private String ifsc;
  /** PII: masked without VIEW_SALARIES and in lists, never logged or audited. */
  @ToString.Exclude private String upiId;
  /**
   * Shifts given over time (employee-shifts S2.1), sorted by {@code from}, one entry per date; a
   * day uses the latest entry with {@code from <= day}. Empty or null = the shop's hours. Own
   * hours ({@code workStart}/{@code workEnd}) win over the shift (D2).
   */
  private List<ShiftChange> shiftChanges;
  /** PF, ESI and professional tax for this person (statutory T1); null = all apply, no ids. */
  @ToString.Exclude private Statutory statutory;
  /** Optimistic lock; a lost update returns 409 HR_CONCURRENT_UPDATE. */
  @Version private Long revision;
  private Instant createdAt;
  private String createdByUserId;
  private Instant updatedAt;
  private String updatedByUserId;

  /** Pay that applies from {@code effectiveFrom} (YYYY-MM) on (R4.12). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class SalaryRevision {
    private String effectiveFrom;
    private PayType payType;
    private BigDecimal amount;
    private Instant createdAt;
    private String createdByUserId;
    /**
     * This employee's own salary structure (salary-structure S3); null = the shop's. Not used for
     * a daily wage.
     */
    private SalaryStructure structure;

    public SalaryRevision(String effectiveFrom, PayType payType, BigDecimal amount,
        Instant createdAt, String createdByUserId) {
      this(effectiveFrom, payType, amount, createdAt, createdByUserId, null);
    }
  }

  /** A shift given from a date on (employee-shifts S2.1). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class ShiftChange {
    /** yyyy-MM-dd. */
    private String from;
    /** {@code HrSettings.Shift.id}; null = the shop's hours (D3). */
    private String shiftId;
    private Instant at;
    private String byUserId;
  }

  /**
   * This person's PF / ESI / professional tax choices and ids (statutory T1). Hidden without
   * VIEW_SALARIES, like the payment details; the ids are never logged or audited.
   */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Statutory {
    /** Not a PF member (e.g. joined above the ceiling). null = false. */
    private Boolean pfOptOut;
    /** Not in ESI (e.g. the shop's area is not covered). null = false. */
    private Boolean esiOptOut;
    /** No professional tax (e.g. Maharashtra women up to ₹25,000). null = false. */
    private Boolean ptExempt;
    /** Universal Account Number, 12 digits; null = not known. */
    private String uan;
    /** ESI insurance number, 10 or 17 digits; null = not known. */
    private String esiNumber;
  }
}
