package com.inventory.documentservice.service.api;

import com.inventory.documentservice.api.PlanReceiptDocument;
import com.inventory.documentservice.api.PlanReceiptDocuments;
import com.inventory.documentservice.service.receipt.PlanReceiptPdfService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** {@link PlanReceiptDocuments} for other modules: hands the api record to the receipt renderer. */
@Service
@RequiredArgsConstructor
public class PlanReceiptDocumentsImpl implements PlanReceiptDocuments {

  private final PlanReceiptPdfService planReceiptPdfService;

  @Override
  public byte[] pdf(PlanReceiptDocument document) {
    return planReceiptPdfService.pdf(document);
  }
}
