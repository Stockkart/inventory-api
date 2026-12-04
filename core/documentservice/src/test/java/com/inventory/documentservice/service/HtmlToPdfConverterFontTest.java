package com.inventory.documentservice.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class HtmlToPdfConverterFontTest {

  private final HtmlToPdfConverter converter = new HtmlToPdfConverter();

  @Test
  void rendersRupeeGlyphWithEmbeddedFont() throws IOException {
    PdfFont noto = new PdfFont("Noto Sans", 400,
        () -> getClass().getResourceAsStream("/fonts/NotoSans-Regular.ttf"));

    byte[] pdf = converter.convert(
        "<html><body style=\"font-family:'Noto Sans'\">Total ₹9.75</body></html>", List.of(noto));

    assertThat(new String(pdf, 0, 4)).isEqualTo("%PDF");
    try (PDDocument doc = PDDocument.load(pdf)) {
      assertThat(new PDFTextStripper().getText(doc)).contains("₹9.75");
      assertThat(doc.getDocumentCatalog().getPages().getCount()).isEqualTo(1);
    }
  }

  @Test
  void convertWithoutFontsStillWorks() throws IOException {
    byte[] pdf = converter.convert("<html><body>Hello</body></html>");

    assertThat(new String(pdf, 0, 4)).isEqualTo("%PDF");
  }
}
