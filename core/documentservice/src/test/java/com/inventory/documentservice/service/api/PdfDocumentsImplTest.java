package com.inventory.documentservice.service.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

class PdfDocumentsImplTest {

  private static byte[] page(float width, float height) throws IOException {
    try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      doc.addPage(new PDPage(new PDRectangle(width, height)));
      doc.save(out);
      return out.toByteArray();
    }
  }

  @Test
  void joinsInOrderKeepingEachPagesOwnLength() throws IOException {
    byte[] both = new PdfDocumentsImpl().join(List.of(page(204, 500), page(204, 300)));

    try (PDDocument doc = PDDocument.load(both)) {
      assertEquals(2, doc.getNumberOfPages());
      assertEquals(500f, doc.getPage(0).getMediaBox().getHeight());
      assertEquals(300f, doc.getPage(1).getMediaBox().getHeight());
    }
  }
}
