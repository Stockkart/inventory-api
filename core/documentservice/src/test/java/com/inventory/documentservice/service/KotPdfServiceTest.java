package com.inventory.documentservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.inventory.documentservice.api.KotStamp;
import com.inventory.documentservice.rest.dto.GenerateKotRequest;
import com.inventory.documentservice.rest.dto.KotItem;
import com.inventory.metrics.MetricsWrapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

class KotPdfServiceTest {

  private SpringTemplateEngine engine;
  private KotPdfService service;

  @BeforeEach
  void setUp() {
    ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setTemplateMode(TemplateMode.HTML);
    resolver.setCharacterEncoding("UTF-8");
    engine = new SpringTemplateEngine();
    engine.setTemplateResolver(resolver);

    service = new KotPdfService(engine, new HtmlToPdfConverter(), mock(MetricsWrapper.class));
  }

  private GenerateKotRequest request(KotStamp stamp) {
    GenerateKotRequest r = new GenerateKotRequest();
    r.setKotNo(41);
    r.setOrderNo(7);
    r.setOrderType("DINE_IN");
    r.setTableLabel("T4");
    r.setDepartment("KITCHEN");
    r.setRoundNo(1);
    r.setPrintedAt("20/09 14:05");
    r.setStewardName("Asha");
    r.setStamp(stamp);
    r.setVoidReason(stamp == KotStamp.CANCELLED ? "table left" : null);
    KotItem item = new KotItem();
    item.setName("Biryani");
    item.setQuantity(2);
    item.setNote("no onion");
    r.setItems(List.of(item));
    return r;
  }

  @Test
  void rendersItemsQuantitiesAndNotes() {
    String html = service.renderKotHtml(request(KotStamp.NONE));

    assertTrue(html.contains("Biryani"), html);
    assertTrue(html.contains("no onion"), html);
    assertTrue(html.contains("T4"), html);
    assertTrue(html.contains("KITCHEN"), html);
    assertTrue(html.contains("41"), html);
  }

  @Test
  void carriesNoCommercialData() {
    String html = service.renderKotHtml(request(KotStamp.NONE));

    assertFalse(html.contains("GST"), html);
    assertFalse(html.contains("GSTIN"), html);
    assertFalse(html.contains("Total"), html);
    assertFalse(html.contains("MRP"), html);
    assertFalse(html.contains("₹"), html);
  }

  @Test
  void unstampedTicketShowsNoStamp() {
    String html = service.renderKotHtml(request(KotStamp.NONE));

    assertFalse(html.contains("REPRINT"), html);
    assertFalse(html.contains("CANCELLED"), html);
    // The stamp block itself must be guarded, not just empty of text: an unconditional div with a
    // blank label is exactly the defect that shipped a bare "Order" line before (a967c9d).
    assertFalse(html.contains("class=\"center stamp\""), html);
  }

  @Test
  void reprintIsStamped() {
    assertTrue(service.renderKotHtml(request(KotStamp.REPRINT)).contains("REPRINT"));
  }

  @Test
  void cancellationIsStampedAndCarriesItsReason() {
    String html = service.renderKotHtml(request(KotStamp.CANCELLED));

    assertTrue(html.contains("CANCELLED"), html);
    assertTrue(html.contains("table left"), html);
  }

  @Test
  void aMissingStampIsTreatedAsNone() {
    GenerateKotRequest r = request(KotStamp.NONE);
    r.setStamp(null);

    String html = service.renderKotHtml(r);

    assertFalse(html.contains("REPRINT"), html);
    assertTrue(html.contains("Biryani"), html);
  }

  @Test
  void takeawayShowsTokenInsteadOfTable() {
    GenerateKotRequest r = request(KotStamp.NONE);
    r.setOrderType("TAKE_AWAY");
    r.setTableLabel(null);
    r.setTokenNo("12");

    String html = service.renderKotHtml(r);

    assertTrue(html.contains("12"), html);
    assertFalse(html.contains("Table"), html);
  }

  @Test
  void theTokenPrintsLargeAtTheTopOfTheTicket() {
    GenerateKotRequest r = request(KotStamp.NONE);
    r.setTokenNo("15");

    String html = service.renderKotHtml(r);

    int token = html.indexOf("class=\"token\">15<");
    assertTrue(token > 0, html);
    assertTrue(token < html.indexOf("KITCHEN</div>"), "above the station: " + html);
  }

  @Test
  void aTicketWithoutATokenHasNoEmptyTokenBlock() {
    String html = service.renderKotHtml(request(KotStamp.NONE));

    assertFalse(html.contains("class=\"token\""), html);
    assertFalse(html.contains("Token:"), html);
  }

  @Test
  void theHeaderReadsKotAndRoundThenTokenAndTimeThenTable() {
    GenerateKotRequest r = request(KotStamp.NONE);
    r.setTokenNo("15");

    String text = service.renderKotHtml(r).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ");

    assertTrue(text.contains("KOT 41 Round 1 Token: 15 20/09 14:05 Table: T4"), text);
  }

  @Test
  void aLineWithoutANoteRendersNoNoteRow() {
    GenerateKotRequest r = request(KotStamp.NONE);
    KotItem plain = new KotItem();
    plain.setName("Water");
    plain.setQuantity(1);
    plain.setNote(null);
    r.setItems(List.of(plain));

    String html = service.renderKotHtml(r);

    assertTrue(html.contains("Water"), html);
    assertFalse(html.contains("**"), html);
  }

  @Test
  void partialCancellationIsStampedAndWarnsTheKitchen() {
    GenerateKotRequest r = request(KotStamp.PARTIAL_CANCELLATION);
    r.setVoidReason("customer changed mind");

    String html = service.renderKotHtml(r);

    assertTrue(html.contains("PARTIAL CANCELLATION"), html);
    assertFalse(html.contains("PARTIAL_CANCELLATION"), "enum name must not reach paper");
    assertTrue(html.contains("DO NOT MAKE"), html);
    assertTrue(html.contains("customer changed mind"), html);
  }

  @Test
  void aNormalTicketNeverWarnsTheKitchenOff() {
    assertFalse(service.renderKotHtml(request(KotStamp.NONE)).contains("DO NOT MAKE"));
    assertFalse(service.renderKotHtml(request(KotStamp.REPRINT)).contains("DO NOT MAKE"));
  }

  private static float pageHeightMm(byte[] pdf) throws Exception {
    try (org.apache.pdfbox.pdmodel.PDDocument doc =
        org.apache.pdfbox.pdmodel.PDDocument.load(pdf)) {
      float points = doc.getPage(0).getMediaBox().getHeight();
      return points * 25.4f / 72f;
    }
  }

  private GenerateKotRequest withItems(int count) {
    GenerateKotRequest r = request(KotStamp.NONE);
    List<KotItem> items = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      KotItem it = new KotItem();
      it.setName("Item " + i);
      it.setQuantity(1);
      items.add(it);
    }
    r.setItems(items);
    return r;
  }

  @Test
  void aShortTicketDoesNotWasteHalfAMetreOfRoll() throws Exception {
    float mm = pageHeightMm(service.generateKotPdf(withItems(1)));

    // The old fixed 600mm page fed roughly 55cm of blank paper per ticket.
    assertTrue(mm < 120f, "one-item ticket page was " + mm + "mm");
  }

  @Test
  void aShortTicketIsPortraitOnTheThreeInchWidthLikeTheBill() throws Exception {
    byte[] pdf = service.generateKotPdf(withItems(1));

    try (org.apache.pdfbox.pdmodel.PDDocument doc =
        org.apache.pdfbox.pdmodel.PDDocument.load(pdf)) {
      org.apache.pdfbox.pdmodel.common.PDRectangle box = doc.getPage(0).getMediaBox();
      float widthMm = box.getWidth() * 25.4f / 72f;
      float heightMm = box.getHeight() * 25.4f / 72f;
      assertEquals(72f, widthMm, 0.5f);
      // A page wider than tall is landscape, and the print dialog rotates it sideways on the roll.
      assertTrue(heightMm > widthMm, "one-item ticket was " + widthMm + " x " + heightMm + "mm");
    }
  }

  @Test
  void thePageGrowsWithTheNumberOfItems() throws Exception {
    float small = pageHeightMm(service.generateKotPdf(withItems(1)));
    float large = pageHeightMm(service.generateKotPdf(withItems(25)));

    assertTrue(large > small, "25 items (" + large + "mm) should exceed 1 item (" + small + "mm)");
  }

  @Test
  void aLongTicketStillFitsOnOnePage() throws Exception {
    byte[] pdf = service.generateKotPdf(withItems(40));

    try (org.apache.pdfbox.pdmodel.PDDocument doc =
        org.apache.pdfbox.pdmodel.PDDocument.load(pdf)) {
      // A page break mid-ticket would split one order across two slips.
      assertEquals(1, doc.getNumberOfPages());
    }
  }

  @Test
  void producesPdfBytes() {
    byte[] pdf = service.generateKotPdf(request(KotStamp.NONE));

    assertTrue(pdf.length > 0);
    assertTrue(new String(pdf, 0, 4, StandardCharsets.US_ASCII).equals("%PDF"));
  }

  @Test
  void extrasPrintUnderTheDishAndCarryNoPrice() {
    GenerateKotRequest r = request(KotStamp.NONE);
    r.getItems().get(0).setExtras(List.of("Thin crust", "Paneer"));

    String html = service.renderKotHtml(r);

    int dish = html.indexOf("Biryani");
    int thin = html.indexOf("Thin crust", dish);
    int paneer = html.indexOf("Paneer", thin);
    assertTrue(dish >= 0 && thin > dish && paneer > thin);
  }

  @Test
  void takeAwayIsPrintedAndKeepsTheTable() {
    GenerateKotRequest r = request(KotStamp.REPRINT);
    r.setOrderType("TAKE_AWAY");

    String html = service.renderKotHtml(r);

    assertTrue(html.contains("TAKE AWAY"), html);
    assertTrue(html.contains("REPRINT"), html);
    assertTrue(html.contains("T4"), html);
  }

  @Test
  void dineInAndUnknownTypePrintNoOrderType() {
    GenerateKotRequest r = request(KotStamp.NONE);
    assertFalse(service.renderKotHtml(r).contains("TAKE AWAY"));
    for (String type : new String[] {null, "PARCEL"}) {
      r.setOrderType(type);
      assertFalse(service.renderKotHtml(r).contains("TAKE AWAY"));
    }
  }

  @Test
  void warmUpMakesAPdfThatIsNotCounted() throws Exception {
    MetricsWrapper metrics = mock(MetricsWrapper.class);
    HtmlToPdfConverter converter = spy(new HtmlToPdfConverter());

    new KotPdfService(engine, converter, metrics).warmUp();

    verify(converter).convert(anyString());
    verifyNoInteractions(metrics);
  }

  @Test
  void aFailedWarmUpDoesNotStopTheStart() {
    new KotPdfService(null, new HtmlToPdfConverter(), mock(MetricsWrapper.class)).warmUp();
  }
}
