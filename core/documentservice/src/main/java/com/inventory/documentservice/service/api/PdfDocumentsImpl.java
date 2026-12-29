package com.inventory.documentservice.service.api;

import com.inventory.documentservice.api.PdfDocuments;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.springframework.stereotype.Service;

@Service
public class PdfDocumentsImpl implements PdfDocuments {

  @Override
  public byte[] join(List<byte[]> parts) {
    PDFMergerUtility merger = new PDFMergerUtility();
    parts.forEach(part -> merger.addSource(new ByteArrayInputStream(part)));
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    merger.setDestinationStream(out);
    try {
      merger.mergeDocuments(MemoryUsageSetting.setupMainMemoryOnly());
    } catch (IOException e) {
      throw new UncheckedIOException("Could not put the documents together", e);
    }
    return out.toByteArray();
  }
}
