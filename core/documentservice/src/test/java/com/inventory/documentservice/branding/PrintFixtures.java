package com.inventory.documentservice.branding;

import com.inventory.documentservice.rest.dto.CreditNoteItem;
import com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.rest.dto.InvoiceItem;
import com.inventory.documentservice.rest.dto.InvoiceTaxRateRow;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** A fixed bill and a fixed note, and the template engine the application renders them with. */
final class PrintFixtures {

  private PrintFixtures() {}

  static TemplateEngine templateEngine() {
    ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setTemplateMode(TemplateMode.HTML);
    resolver.setCharacterEncoding("UTF-8");
    SpringTemplateEngine engine = new SpringTemplateEngine();
    engine.setTemplateResolver(resolver);
    return engine;
  }

  /** A tax invoice with two rates; {@code lines} rows, so a large value runs over several pages. */
  static GenerateInvoiceRequest invoice(int lines) {
    GenerateInvoiceRequest r = new GenerateInvoiceRequest();
    r.setInvoiceNo("INV-00042");
    r.setInvoiceDate("11-12-2026");
    r.setInvoiceTime("10:15 AM");
    r.setBillingMode("REGULAR");
    r.setDocumentType("SALE");
    r.setShopName("City Care Pharmacy");
    r.setShopAddress("12 MG Road, Jaipur, Rajasthan, 302001");
    r.setShopDlNo("DL-20B-1234");
    r.setShopFssai("12345678901234");
    r.setShopGstin("08ABCDE1234F1Z5");
    r.setShopPhone("9828606899");
    r.setShopEmail("shop@example.com");
    r.setShopTagline("Care you can trust");
    r.setShopPan("ABCDE1234F");
    r.setPlaceOfSupply("Rajasthan");
    r.setCustomerName("Asha Verma");
    r.setCustomerAddress("4 Lake View, Jaipur");
    r.setCustomerPhone("9000000001");
    r.setCustomerEmail("asha@example.com");
    r.setCustomerGstin("08AAAAA0000A1Z5");
    r.setCustomerPan("AAAAA0000A");
    r.setCustomerDlNo("DL-99");
    List<InvoiceItem> items = new ArrayList<>();
    for (int i = 1; i <= lines; i++) {
      InvoiceItem item = new InvoiceItem();
      item.setQuantity(new BigDecimal(i % 3 + 1));
      item.setName("Paracetamol 500 mg strip " + i);
      item.setHsn("3004");
      item.setPack("1X10");
      item.setCompanyName("Cipla");
      item.setExpiryDate("06/28");
      item.setBatchNo("B" + (1000 + i));
      item.setMaximumRetailPrice(new BigDecimal("30.00"));
      item.setPriceToRetail(new BigDecimal("25.00"));
      item.setSaleAdditionalDiscount(new BigDecimal("2.00"));
      item.setTotalAmount(new BigDecimal("26.25"));
      item.setCgst("2.5");
      item.setSgst("2.5");
      item.setGstPercent(new BigDecimal("5"));
      items.add(item);
    }
    r.setItems(items);
    r.setSubTotal(new BigDecimal("365.13"));
    r.setDiscountTotal(new BigDecimal("10.00"));
    r.setSaleAdditionalDiscountTotal(new BigDecimal("5.00"));
    r.setSgstAmount(new BigDecimal("13.44"));
    r.setCgstAmount(new BigDecimal("13.46"));
    r.setSgstPercent(new BigDecimal("2.5"));
    r.setCgstPercent(new BigDecimal("2.5"));
    r.setTaxTotal(new BigDecimal("26.90"));
    r.setTaxRateRows(
        List.of(
            new InvoiceTaxRateRow(
                new BigDecimal("2.5"),
                new BigDecimal("2.5"),
                new BigDecimal("298.62"),
                new BigDecimal("7.47"),
                new BigDecimal("7.46"),
                BigDecimal.ZERO,
                BigDecimal.ZERO),
            new InvoiceTaxRateRow(
                new BigDecimal("9"),
                new BigDecimal("9"),
                new BigDecimal("66.51"),
                new BigDecimal("5.99"),
                new BigDecimal("5.98"),
                BigDecimal.ZERO,
                BigDecimal.ZERO)));
    r.setDeliveryCharge(new BigDecimal("20.00"));
    r.setRoundOff(new BigDecimal("-0.03"));
    r.setGrandTotal(new BigDecimal("412.00"));
    r.setTotalMRPAmount(new BigDecimal("450.00"));
    r.setTotalAmountSaved(new BigDecimal("38.00"));
    r.setPaymentMethod("CASH");
    r.setAmountInWords("Rupees Four Hundred Twelve Only");
    r.setFooterNote("Thank you. Goods once sold are not taken back.");
    return r;
  }

  /** The same bill printed as an estimate. */
  static GenerateInvoiceRequest estimate(int lines) {
    GenerateInvoiceRequest r = invoice(lines);
    r.setDocumentType("ESTIMATE");
    r.setBillingMode("BASIC");
    r.setInvoiceNo("EST-00007");
    r.setShowTaxDetails(false);
    return r;
  }

  /** A customer credit note, or with {@code VENDOR} the debit note sent to a supplier. */
  static GenerateCreditNoteRequest creditNote(String partyRole) {
    GenerateCreditNoteRequest r = new GenerateCreditNoteRequest();
    r.setCreditNoteNo("CN-00009");
    r.setNoteDate("11-12-2026");
    r.setNoteTime("11:30 AM");
    r.setAgainstInvoiceNo("INV-00042");
    r.setPartyRole(partyRole);
    r.setShopName("City Care Pharmacy");
    r.setShopAddress("12 MG Road, Jaipur, Rajasthan, 302001");
    r.setShopDlNo("DL-20B-1234");
    r.setShopFssai("12345678901234");
    r.setShopGstin("08ABCDE1234F1Z5");
    r.setShopPhone("9828606899");
    r.setShopEmail("shop@example.com");
    r.setShopTagline("Care you can trust");
    r.setShopPan("ABCDE1234F");
    r.setPlaceOfSupply("Rajasthan");
    r.setPartyName("Asha Verma");
    r.setPartyAddress("4 Lake View, Jaipur");
    r.setPartyGstin("08AAAAA0000A1Z5");
    r.setPartyPan("AAAAA0000A");
    r.setPartyPhone("9000000001");
    r.setPartyEmail("asha@example.com");
    r.setPartyDlNo("DL-99");
    List<CreditNoteItem> items = new ArrayList<>();
    for (int i = 1; i <= 3; i++) {
      CreditNoteItem item = new CreditNoteItem();
      item.setQuantity(new BigDecimal(i));
      item.setName("Paracetamol 500 mg strip " + i);
      item.setHsn("3004");
      item.setCompanyName("Cipla");
      item.setBatchNo("B" + (1000 + i));
      item.setExpiryDate("06/28");
      item.setUnitPrice(new BigDecimal("25.00"));
      item.setTaxableValue(new BigDecimal("25.00"));
      item.setCgstAmount(new BigDecimal("0.63"));
      item.setSgstAmount(new BigDecimal("0.62"));
      item.setLineTotal(new BigDecimal("26.25"));
      item.setCgst("2.5");
      item.setSgst("2.5");
      item.setGstPercent(new BigDecimal("5"));
      item.setMaximumRetailPrice(new BigDecimal("30.00"));
      item.setPriceToRetail(new BigDecimal("25.00"));
      item.setDiscountPercent(new BigDecimal("2.00"));
      items.add(item);
    }
    r.setItems(items);
    r.setTaxableTotal(new BigDecimal("75.00"));
    r.setSgstAmount(new BigDecimal("1.86"));
    r.setCgstAmount(new BigDecimal("1.89"));
    r.setSgstPercent(new BigDecimal("2.5"));
    r.setCgstPercent(new BigDecimal("2.5"));
    r.setTaxTotal(new BigDecimal("3.75"));
    r.setRoundOff(new BigDecimal("0.25"));
    r.setGrandTotal(new BigDecimal("79.00"));
    r.setPaymentMethod("CASH");
    r.setAmountInWords("Rupees Seventy Nine Only");
    r.setFooterNote("Thank you.");
    r.setReason("Damaged strip");
    return r;
  }
}
