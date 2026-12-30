package com.inventory.documentservice.service.hr;

import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.api.PayslipLook;
import com.inventory.documentservice.api.PrinterType;
import com.inventory.documentservice.domain.PrintBranding;
import com.inventory.documentservice.rest.dto.hr.PayslipDocumentRequest;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.documentservice.utils.constants.DocumentMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Payslip PDF (HR R10.1–R10.3): Thymeleaf template {@code templates/hr/payslip.html} rendered
 * through {@link HtmlToPdfConverter}, like invoices. One page; nothing is stored. The shop's look
 * (layout, colour, sections, texts, bill logo and signature) is applied here (payslip-template
 * T3).
 */
@Slf4j
@Service
public class PayslipPdfService {

  static final String TEMPLATE = "hr/payslip";
  static final String DEFAULT_TITLE = "Payslip";
  static final String COMPACT = "COMPACT";

  @Autowired private TemplateEngine templateEngine;

  @Autowired private HtmlToPdfConverter htmlToPdfConverter;

  @Autowired private MetricsWrapper metrics;

  /** @return the PDF bytes */
  public byte[] generate(PayslipDocumentRequest request) {
    try {
      byte[] pdf = htmlToPdfConverter.convert(renderHtml(request));
      metrics.record(DocumentMetricsConstants.GENERATED_TOTAL, 1,
          "module", DocumentMetricsConstants.MODULE, "operation", "payslip_pdf");
      return pdf;
    } catch (Exception e) {
      // exception class only: a template error can quote the payslip's values
      log.error("Error generating payslip PDF: {}", e.getClass().getSimpleName());
      throw new IllegalStateException("Failed to generate payslip PDF", e);
    }
  }

  /**
   * The payslip as HTML (also what the PDF renders), in the shop's look (payslip-template T3). A
   * request without a look, or with {@link PayslipLook#DEFAULT}, renders today's payslip.
   */
  public String renderHtml(PayslipDocumentRequest request) {
    PayslipLook look = request.getLook() != null ? request.getLook() : PayslipLook.DEFAULT;
    PayslipLook.Sections show = look.sections() != null ? look.sections()
        : PayslipLook.Sections.DEFAULT;
    Context context = new Context();
    context.setVariable("title", hasText(look.title()) ? look.title().trim() : DEFAULT_TITLE);
    context.setVariable("shopName", text(request.getShopName()));
    context.setVariable("shopAddress", show.shopAddress() ? request.getShopAddress() : null);
    context.setVariable("employeeName", text(request.getEmployeeName()));
    context.setVariable("employeeCode", text(request.getEmployeeCode()));
    context.setVariable("showDesignation", show.designation());
    context.setVariable("designation", request.getDesignation());
    context.setVariable("details", details(request, show));
    context.setVariable("periodLabel", text(request.getPeriodLabel()));
    List<PayslipDocumentRequest.Row> dayRows =
        show.dayCounts() && request.getDayRows() != null ? request.getDayRows() : List.of();
    context.setVariable("showDayCounts", show.dayCounts());
    context.setVariable("dayRows", dayRows);
    context.setVariable("dayLine", dayLine(dayRows));
    context.setVariable("earnings", money(request.getEarnings()));
    context.setVariable("deductions", money(request.getDeductions()));
    context.setVariable("employerContributions",
        show.employerContributions() ? money(request.getEmployerContributions()) : List.of());
    context.setVariable("employeeIds", show.statutoryIds() && request.getEmployeeIds() != null
        ? request.getEmployeeIds() : List.of());
    context.setVariable("grossPay", money(request.getGrossPay()));
    context.setVariable("totalDeductions", money(request.getTotalDeductions()));
    context.setVariable("netBeforeRounding", money(request.getNetBeforeRounding()));
    BigDecimal rounding = request.getRounding();
    context.setVariable("showRounding", rounding != null && rounding.signum() != 0);
    context.setVariable("rounding", rounding != null && rounding.signum() > 0
        ? "+" + money(rounding) : money(rounding));
    context.setVariable("netPay", money(request.getNetPay()));
    context.setVariable("showAmountInWords", show.amountInWords());
    context.setVariable("netPayInWords", text(request.getNetPayInWords()));
    context.setVariable("showAdvance", show.advanceBalance() && request.getAdvanceBalance() != null);
    context.setVariable("advanceBalance", money(request.getAdvanceBalance()));
    context.setVariable("paymentNote", show.paymentNote() ? request.getPaymentNote() : null);
    context.setVariable("generatedAtLabel", text(request.getGeneratedAtLabel()));

    boolean compact = COMPACT.equalsIgnoreCase(look.layout());
    String accent = colour(look.accentColor());
    String headerNote = hasText(look.headerNote()) ? look.headerNote().trim() : null;
    String footerNote = hasText(look.footerNote()) ? look.footerNote().trim() : null;
    context.setVariable("compact", compact);
    context.setVariable("accent", accent);
    context.setVariable("accentLight", accent != null ? tint(accent) : null);
    context.setVariable("headerNote", headerNote);
    context.setVariable("footerNote", footerNote);
    if (look.logo() != null || look.signature() != null) {
      // the bill's own sizes and positions; no watermark on a payslip (P2)
      PrintBranding.apply(context, new InvoiceBrandingView(look.logo(), look.logoPosition(),
          look.logoSize(), look.signature(), look.signatureSize(), null), PrinterType.NORMAL);
    }
    Object logoPosition = context.getVariable("logoPosition");
    context.setVariable("sideLogo", context.getVariable("logoSrc") != null
        && !"center".equals(logoPosition));
    // the extra styles only when something on the page needs them, so today's page is unchanged
    context.setVariable("styled", compact || accent != null || headerNote != null
        || footerNote != null || context.getVariable("hasBranding") != null);
    return templateEngine.process(TEMPLATE, context);
  }

  /**
   * Join date and how the pay is paid, as label/value pairs for one row of the employee box.
   * Only the last 4 digits of an account are ever printed, whatever the caller sent.
   */
  static List<String[]> details(PayslipDocumentRequest request, PayslipLook.Sections show) {
    List<String[]> out = new ArrayList<>();
    if (show.joinDate() && hasText(request.getJoinDateLabel())) {
      out.add(new String[] {"Join date", request.getJoinDateLabel()});
    }
    if (show.bankAccount()) {
      String last4 = last4(request.getBankAccountLast4());
      String method = hasText(request.getPaymentMethodLabel())
          ? request.getPaymentMethodLabel() : null;
      if (method != null || last4 != null) {
        out.add(new String[] {"Paid by", last4 == null ? method
            : method == null ? "Account ending " + last4
            : method + ", account ending " + last4});
      }
    }
    return out;
  }

  /** The last 4 letters or digits of an account number; null when there are none. */
  static String last4(String account) {
    if (account == null) {
      return null;
    }
    String plain = account.replaceAll("[^A-Za-z0-9]", "");
    return plain.isEmpty() ? null : plain.substring(Math.max(0, plain.length() - 4));
  }

  /** Compact layout: the day counts on one line, e.g. "Present 24 | Paid days 28 of 30". */
  private static String dayLine(List<PayslipDocumentRequest.Row> rows) {
    List<String> parts = new ArrayList<>();
    for (PayslipDocumentRequest.Row row : rows) {
      if (row != null) {
        parts.add(text(row.getLabel()) + " " + text(row.getValue()));
      }
    }
    return String.join(" | ", parts);
  }

  /** A {@code #RRGGBB} colour as it is, anything else null (the grey of today's payslip). */
  static String colour(String hex) {
    return hex != null && hex.matches("#[0-9A-Fa-f]{6}") ? hex.toUpperCase(Locale.ROOT) : null;
  }

  /** The colour mixed with 88 % white: the background of table headings and the net pay box. */
  static String tint(String hex) {
    int rgb = Integer.parseInt(hex.substring(1), 16);
    int r = mix((rgb >> 16) & 0xFF);
    int g = mix((rgb >> 8) & 0xFF);
    int b = mix(rgb & 0xFF);
    return String.format(Locale.ROOT, "#%02X%02X%02X", r, g, b);
  }

  private static int mix(int channel) {
    return Math.round(channel * 0.12f + 255 * 0.88f);
  }

  private static boolean hasText(String value) {
    return value != null && !value.isBlank();
  }

  /** "Rs. 1,23,456.00": Indian digit grouping; the PDF's built-in fonts have no rupee sign. */
  static String money(BigDecimal amount) {
    if (amount == null) {
      return "";
    }
    String plain = amount.setScale(2, RoundingMode.HALF_UP).abs().toPlainString();
    String whole = plain.substring(0, plain.length() - 3);
    // last three digits, then groups of two (lakh, crore): 12,34,567
    StringBuilder grouped = new StringBuilder();
    int head = whole.length() > 3 ? whole.length() - 3 : 0;
    String rest = whole.substring(0, head);
    for (int i = 0; i < rest.length(); i++) {
      grouped.append(rest.charAt(i));
      if ((rest.length() - i - 1) % 2 == 0) {
        grouped.append(',');
      }
    }
    grouped.append(whole.substring(head));
    return "Rs. " + (amount.signum() < 0 ? "-" : "") + grouped + plain.substring(plain.length() - 3);
  }

  private static List<String[]> money(List<PayslipDocumentRequest.Item> items) {
    List<String[]> out = new ArrayList<>();
    if (items != null) {
      for (PayslipDocumentRequest.Item i : items) {
        out.add(new String[] {text(i.getLabel()), money(i.getAmount())});
      }
    }
    return out;
  }

  private static String text(String value) {
    return value != null ? value : "";
  }
}
