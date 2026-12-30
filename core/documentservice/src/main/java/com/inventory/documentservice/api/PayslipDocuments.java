package com.inventory.documentservice.api;

/** Renders payslips. */
public interface PayslipDocuments {

  /** @return the payslip as a PDF */
  byte[] pdf(PayslipDocument document);

  /** @return the payslip as the HTML the PDF is made from (the settings preview, T4) */
  String html(PayslipDocument document);
}
