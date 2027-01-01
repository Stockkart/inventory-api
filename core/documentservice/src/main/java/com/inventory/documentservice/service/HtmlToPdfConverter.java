package com.inventory.documentservice.service;

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder;
import com.openhtmltopdf.pdfboxout.PdfBoxRenderer;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * Shared HTML → PDF conversion (OpenHTMLToPDF). Document-specific services own Thymeleaf
 * rendering; this component owns the byte pipeline.
 */
@Component
public class HtmlToPdfConverter {

  /** CSS pixels are defined at 96dpi; PDF points at 72. */
  private static final float MM_PER_CSS_PX = 25.4f / 96f;

  private static final float ROLL_TAIL_MM = 8f;
  /**
   * Taller than the widest roll page (72mm) is wide, so the page is always portrait. A short ticket on a 40mm
   * floor came out wider than tall, and the print dialog turned it sideways.
   */
  private static final float ROLL_MIN_PAGE_MM = 80f;

  public byte[] convert(String html) throws IOException {
    return convert(html, List.of());
  }

  /** As {@link #convert(String)}, embedding {@code fonts} so glyphs such as the rupee sign print. */
  public byte[] convert(String html, List<PdfFont> fonts) throws IOException {
    try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
      PdfRendererBuilder builder = new PdfRendererBuilder();
      for (PdfFont font : fonts) {
        builder.useFont(font.source()::get, font.family(), font.weight(),
            BaseRendererBuilder.FontStyle.NORMAL, true);
      }
      builder.withHtmlContent(html, null);
      builder.toStream(outputStream);
      builder.run();
      return outputStream.toByteArray();
    }
  }

  /**
   * Lay the document out without producing a PDF, and report how tall its content actually is.
   *
   * <p>For a continuous roll there is no natural page height: a fixed one either clips a long
   * document or feeds blank paper after a short one. Measuring lets the caller size the page to
   * the content. Render the probe on a page tall enough that nothing paginates, or this measures
   * only the first page.
   */
  public float measureContentHeightMm(String html) {
    PdfRendererBuilder builder = new PdfRendererBuilder();
    builder.withHtmlContent(html, null);
    builder.toStream(ByteArrayOutputStream.nullOutputStream());
    try (PdfBoxRenderer renderer = builder.buildPdfRenderer()) {
      renderer.layout();
      float dots = renderer.getRootBox().getHeight();
      float dotsPerPixel = renderer.getSharedContext().getDotsPerPixel();
      return (dots / dotsPerPixel) * MM_PER_CSS_PX;
    }
  }

  /**
   * Render a document for a continuous roll on a page as long as its content.
   *
   * <p>Two passes: lay it out on a page of {@code maxMm}, so nothing paginates, measure what it
   * needs, then render it on a page that size. A fixed height either clips a long document or
   * feeds blank paper after a short one.
   *
   * @param htmlAtHeight the document's markup for a page of the given height in millimetres
   */
  public byte[] convertToRoll(Function<Float, String> htmlAtHeight, float maxMm) throws IOException {
    return convertToRoll(htmlAtHeight, maxMm, ROLL_MIN_PAGE_MM);
  }

  /** As {@link #convertToRoll(Function, float)}, on a page of at least {@code minMm}. */
  public byte[] convertToRoll(Function<Float, String> htmlAtHeight, float maxMm, float minMm)
      throws IOException {
    float contentMm = measureContentHeightMm(htmlAtHeight.apply(maxMm));
    float pageMm = Math.min(maxMm, Math.max(minMm, contentMm + ROLL_TAIL_MM));
    return convert(htmlAtHeight.apply(pageMm));
  }
}
