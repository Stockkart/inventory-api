package com.inventory.documentservice.api;

/** Renders plan payment receipts. */
public interface PlanReceiptDocuments {

  /** @return the receipt as an A4 PDF */
  byte[] pdf(PlanReceiptDocument document);
}
