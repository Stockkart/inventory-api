package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.api.PayslipDocument;
import com.inventory.documentservice.api.PayslipDocuments;
import com.inventory.documentservice.api.PayslipLook;
import com.inventory.documentservice.api.port.ShopPrintBranding;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrSettings;
import com.inventory.hr.domain.model.PayrollLine;
import com.inventory.hr.domain.model.PayrollRun;
import com.inventory.hr.domain.model.PayslipTemplate;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.PayrollRunStatus;
import com.inventory.hr.domain.model.enums.PayslipAccent;
import com.inventory.hr.domain.model.enums.PayslipLayout;
import com.inventory.hr.domain.repository.PayrollLineRepository;
import com.inventory.hr.domain.repository.PayrollRunRepository;
import com.inventory.hr.validation.HrSettingsValidator;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.user.service.ShopServiceAdapter;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Every payslip in the shop's template, with the bill's pictures and the employee's payment
 * details only when the template shows them, and the preview (payslip-template T2–T5).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PayslipTemplateServiceTest {

  private static final String SHOP = "s1";
  private static final String USER = "u1";

  @Mock private MongoTemplate mongoTemplate;
  @Mock private PayrollRunRepository runRepository;
  @Mock private PayrollLineRepository lineRepository;
  @Mock private HrPermissionGuard guard;
  @Mock private PayslipDocuments payslipDocuments;
  @Mock private ShopPrintBranding shopPrintBranding;
  @Mock private ShopServiceAdapter shopServiceAdapter;
  @Mock private MetricsWrapper metrics;
  @Spy private HrSettingsValidator settingsValidator = new HrSettingsValidator();
  @Spy private HrQueryRunner queryRunner = new HrQueryRunner();
  @InjectMocks private PayslipService service;

  private static final InvoiceBrandingView.Image LOGO =
      new InvoiceBrandingView.Image("data:image/png;base64,AA", 600, 300);
  private static final InvoiceBrandingView.Image SIGNATURE =
      new InvoiceBrandingView.Image("data:image/png;base64,BB", 500, 200);
  private static final InvoiceBrandingView.Image WATERMARK =
      new InvoiceBrandingView.Image("data:image/png;base64,CC", 400, 400);

  @BeforeEach
  void setUp() {
    PayrollRun run = new PayrollRun();
    run.setId("r1");
    run.setStatus(PayrollRunStatus.FINALISED);
    run.setPeriod("2025-04");
    when(runRepository.findByShopIdAndId(SHOP, "r1")).thenReturn(Optional.of(run));
    when(lineRepository.findByShopIdAndId(SHOP, "l1"))
        .thenReturn(Optional.of(PayslipServiceTest.line()));
    when(payslipDocuments.pdf(any())).thenReturn(new byte[] {1});
    when(payslipDocuments.html(any())).thenReturn("<html></html>");
    when(shopServiceAdapter.getShopSummary(SHOP))
        .thenReturn(new ShopServiceAdapter.ShopSummary("Sharma Stores", "12 MG Road, Pune"));
  }

  private void storedTemplate(PayslipTemplate template) {
    HrSettings settings = new HrSettings();
    settings.setPayslip(template);
    when(mongoTemplate.findOne(any(Query.class), eq(HrSettings.class))).thenReturn(settings);
  }

  private PayslipDocument downloaded() {
    service.staffPayslip(USER, SHOP, "r1", "l1");
    ArgumentCaptor<PayslipDocument> sent = ArgumentCaptor.forClass(PayslipDocument.class);
    verify(payslipDocuments).pdf(sent.capture());
    return sent.getValue();
  }

  private static PayslipTemplate.Sections bankShown() {
    PayslipTemplate.Sections s = new PayslipTemplate.Sections();
    s.setBankAccount(true);
    s.setJoinDate(true);
    return s;
  }

  @Test
  void noTemplateIsTodaysPayslipWithoutAnyExtraRead() {
    PayslipDocument doc = downloaded();

    assertEquals(PayslipLook.DEFAULT, doc.look());
    verifyNoInteractions(shopPrintBranding);
    verify(mongoTemplate, never()).findOne(any(Query.class), eq(Employee.class));
    assertNull(doc.bankAccountLast4());
  }

  @Test
  void theTemplateAndOnlyTheSwitchedOnPicturesReachThePayslip() {
    PayslipTemplate t = new PayslipTemplate();
    t.setLayout(PayslipLayout.COMPACT);
    t.setAccent(PayslipAccent.NAVY);
    t.setShowLogo(true);
    t.setTitle("Salary slip");
    storedTemplate(t);
    when(shopPrintBranding.a4(SHOP)).thenReturn(
        new InvoiceBrandingView(LOGO, "RIGHT", "LARGE", SIGNATURE, "SMALL", WATERMARK));

    PayslipLook look = downloaded().look();

    assertEquals("COMPACT", look.layout());
    assertEquals("#1F3A68", look.accentColor());
    assertEquals("Salary slip", look.title());
    assertEquals(LOGO, look.logo());
    assertEquals("RIGHT", look.logoPosition());
    assertEquals("LARGE", look.logoSize());
    assertNull(look.signature(), "the signature switch is off");
  }

  @Test
  void aPictureFailureNeverFailsThePayslip() {
    PayslipTemplate t = new PayslipTemplate();
    t.setShowLogo(true);
    t.setShowSignature(true);
    storedTemplate(t);
    when(shopPrintBranding.a4(anyString())).thenThrow(new IllegalStateException("store down"));

    PayslipLook look = downloaded().look();

    assertNull(look.logo());
    assertNull(look.signature());
  }

  @Test
  void bankDetailsAreReadOnlyWhenShownAndOnlyTheLastFourDigitsLeave() {
    PayslipTemplate t = new PayslipTemplate();
    t.setSections(bankShown());
    storedTemplate(t);
    Employee e = new Employee();
    e.setPaymentMethod(HrPaymentMethod.BANK);
    e.setBankAccountNumber("5010 0012 3456 7890");
    when(mongoTemplate.findOne(any(Query.class), eq(Employee.class))).thenReturn(e);

    PayslipDocument doc = downloaded();

    assertEquals("7890", doc.bankAccountLast4());
    assertEquals("Bank transfer", doc.paymentMethodLabel());
    assertEquals("01 Jan 2025", doc.joinDateLabel());
    assertFalse(doc.toString().contains("7890"));
  }

  @Test
  void cashAndUpiPrintNoAccount() {
    Employee cash = new Employee();
    cash.setBankAccountNumber("123456789012");
    PayslipDocument doc = PayslipService.toDocument(PayslipServiceTest.line(), null,
        Instant.EPOCH, PayslipLook.DEFAULT, cash);
    assertEquals("Cash", doc.paymentMethodLabel(), "no method set means cash");
    assertNull(doc.bankAccountLast4());

    Employee upi = new Employee();
    upi.setPaymentMethod(HrPaymentMethod.UPI);
    upi.setBankAccountNumber("123456789012");
    doc = PayslipService.toDocument(PayslipServiceTest.line(), null, Instant.EPOCH,
        PayslipLook.DEFAULT, upi);
    assertEquals("UPI", doc.paymentMethodLabel());
    assertNull(doc.bankAccountLast4());
  }

  @Test
  void thePreviewShowsMadeUpFiguresWithTheShopsRealNameAndPictures() {
    PayslipTemplate t = new PayslipTemplate();
    t.setShowSignature(true);
    t.setSections(bankShown());
    t.setTitle("  Salary slip  ");
    when(shopPrintBranding.a4(SHOP))
        .thenReturn(new InvoiceBrandingView(LOGO, "LEFT", "MEDIUM", SIGNATURE, "MEDIUM", null));

    String html = service.previewHtml(USER, SHOP, t);

    assertEquals("<html></html>", html);
    verify(guard).require(USER, SHOP, HrPermission.MANAGE_SETTINGS);
    ArgumentCaptor<PayslipDocument> sent = ArgumentCaptor.forClass(PayslipDocument.class);
    verify(payslipDocuments).html(sent.capture());
    PayslipDocument doc = sent.getValue();
    assertEquals("Ravi Kumar", doc.employeeName());
    assertEquals("Sharma Stores", doc.shopName());
    assertEquals("12 MG Road, Pune", doc.shopAddress());
    assertEquals("Salary slip", doc.look().title());
    assertEquals(SIGNATURE, doc.look().signature());
    assertNull(doc.look().logo(), "the logo switch is off");
    assertEquals("4321", doc.bankAccountLast4());
    assertNotNull(doc.netPay());
    // no employee, payroll or settings is read for the preview (P10)
    verifyNoInteractions(mongoTemplate, lineRepository, runRepository);
  }

  @Test
  void thePreviewNeedsManageSettings() {
    when(guard.require(USER, SHOP, HrPermission.MANAGE_SETTINGS))
        .thenThrow(new BaseException(ErrorCode.ACCESS_DENIED, "no"));

    assertThrows(BaseException.class, () -> service.previewHtml(USER, SHOP, new PayslipTemplate()));
    verifyNoInteractions(payslipDocuments, shopPrintBranding);
  }

  @Test
  void thePreviewChecksTheTexts() {
    PayslipTemplate t = new PayslipTemplate();
    t.setTitle("x".repeat(41));

    assertThrows(ValidationException.class, () -> service.previewHtml(USER, SHOP, t));
    verifyNoInteractions(payslipDocuments);
  }

  @Test
  void theSamplePayslipAddsUp() {
    PayrollLine l = PayslipPreviewSamples.line(Instant.parse("2026-12-30T10:00:00Z"));

    assertEquals("2026-11", l.getPeriod());
    assertEquals(0, l.getGross().subtract(l.getTotalDeductions()).compareTo(l.getNet()));
    assertTrue(l.getEarnings().stream().map(PayrollLine.EarningItem::getAmount)
        .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add).compareTo(l.getGross()) == 0);
    assertTrue(l.getDeductions().stream().map(PayrollLine.DeductionItem::getAmount)
        .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add)
        .compareTo(l.getTotalDeductions()) == 0);
  }
}
