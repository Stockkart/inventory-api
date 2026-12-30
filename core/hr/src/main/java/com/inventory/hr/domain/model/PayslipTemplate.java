package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.PayslipAccent;
import com.inventory.hr.domain.model.enums.PayslipLayout;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * How the shop's payslips look (payslip-template T1): {@code HrSettings.payslip}, also the body of
 * the preview. Every null means its default, and all defaults together are today's payslip (P7).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PayslipTemplate {

  /** null = STANDARD. */
  private PayslipLayout layout;
  /** null = GREY. */
  private PayslipAccent accent;
  /** The bill's logo (Profile → Invoice); null = false. */
  private Boolean showLogo;
  /** The bill's signature above "Authorised Signatory"; null = false. */
  private Boolean showSignature;
  /** null = every section at its default. */
  private Sections sections;
  /** 1–40 characters; null or blank = "Payslip". */
  private String title;
  /** Under the header, 0–100 characters; null = none. */
  private String headerNote;
  /** In the footer, 0–300 characters; null = none. */
  private String footerNote;

  /**
   * Which parts are printed (P5). null = shown, except {@code joinDate} and {@code bankAccount},
   * which are hidden unless switched on.
   */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Sections {
    private Boolean shopAddress;
    private Boolean designation;
    /** null = hidden. */
    private Boolean joinDate;
    /** Payment method and the last 4 digits of the account; null = hidden. */
    private Boolean bankAccount;
    /** UAN and ESI number. */
    private Boolean statutoryIds;
    private Boolean dayCounts;
    private Boolean employerContributions;
    private Boolean advanceBalance;
    /** Net pay in words. */
    private Boolean amountInWords;
    private Boolean paymentNote;
  }
}
