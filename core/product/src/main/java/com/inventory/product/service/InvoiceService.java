package com.inventory.product.service;

import java.util.LinkedHashMap;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.DotMatrixDocument;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.rest.dto.InvoiceItem;
import com.inventory.documentservice.rest.dto.InvoiceTaxRateRow;
import com.inventory.documentservice.service.DocumentService;
import com.inventory.product.branding.ShopBrandingService;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.DocumentTypes;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.SchemeType;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.pluginengine.VerticalFieldsReader;
import com.inventory.product.service.estimate.EstimateInventoryPolicy;
import com.inventory.product.utils.constants.ProductMetricsConstants;
import com.inventory.common.util.AmountToWordsConverter;
import com.inventory.common.constants.ChargeGst;
import com.inventory.product.utils.CheckoutUtils;
import com.inventory.product.utils.SaleChargeLines;
import com.inventory.product.api.SaleChargeGst;
import com.inventory.product.utils.SaleTaxBreakdown;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.service.CustomerService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Service for generating invoices from purchases.
 */
@Service
@Slf4j
@Transactional(readOnly = true)
public class InvoiceService {

  @Autowired
  private PurchaseRepository purchaseRepository;

  @Autowired
  private ShopRepository shopRepository;

  @Autowired
  private DocumentLots documentLots;

  @Autowired
  private CustomerService customerService;

  @Autowired
  private DocumentService documentService;

  @Autowired
  private InvoiceSettingsService invoiceSettingsService;

  @Autowired
  private EstimateInventoryPolicy estimateInventoryPolicy;

  @Autowired
  private ShopBrandingService shopBrandingService;

  @Autowired(required = false)
  private com.inventory.metrics.MetricsWrapper metrics;

  /**
   * Generate invoice PDF for a purchase.
   *
   * @param purchaseId the purchase ID
   * @param shopId the shop ID for validation
   * @param printerType optional printer type (NORMAL, DOT_MATRIX, THERMAL_3INCH or THERMAL_2INCH);
   *     when blank, uses the shop default from invoice settings
   * @return PDF as byte array
   */
  public byte[] generateInvoicePdf(String purchaseId, String shopId, String printerType) {
    log.info("Generating invoice PDF for purchase: {}, shop: {}", purchaseId, shopId);

    PurchaseInvoiceContext context = loadAndValidate(purchaseId, shopId);
    GenerateInvoiceRequest request =
        buildGenerateInvoiceRequest(context.purchase(), context.shop(), context.settings());

    String resolvedPrinter =
        (printerType != null && !printerType.isBlank())
            ? printerType
            : context.settings().getDefaultPrinterType();
    request.setPrinterType(resolvedPrinter);
    // logo, signature, watermark: what this printer shows (nothing for dot matrix)
    request.setBranding(shopBrandingService.forPrint(context.settings(), resolvedPrinter));

    byte[] pdf = documentService.generateInvoice(request);
    if (metrics != null) {
      metrics.record(ProductMetricsConstants.INVOICES_GENERATED, 1, "module", ProductMetricsConstants.MODULE);
    }
    return pdf;
  }

  /**
   * Render the invoice as fixed-width plain text for the dot matrix print bridge.
   *
   * @param purchaseId the purchase ID
   * @param shopId the shop ID for validation
   * @return 80-column plain text
   */
  public String generateInvoiceText(String purchaseId, String shopId) {
    return renderInvoiceForPrint(purchaseId, shopId).text();
  }

  /**
   * Render the sale for the print bridge: the text, whether it is an invoice or an estimate, and
   * its number. Shop-scoped like every other invoice entry point.
   */
  public DotMatrixDocument renderInvoiceForPrint(String purchaseId, String shopId) {
    log.info("Generating invoice text for purchase: {}, shop: {}", purchaseId, shopId);

    PurchaseInvoiceContext context = loadAndValidate(purchaseId, shopId);
    GenerateInvoiceRequest request =
        buildGenerateInvoiceRequest(context.purchase(), context.shop(), context.settings());
    request.setPrinterType("DOT_MATRIX");

    DotMatrixDocument document = documentService.renderInvoiceForPrint(request);
    if (metrics != null) {
      metrics.record(
          ProductMetricsConstants.INVOICES_GENERATED, 1, "module", ProductMetricsConstants.MODULE);
    }
    return document;
  }

  /**
   * Look up the purchase and its shop, verify the purchase belongs to {@code shopId}, and
   * resolve the shop's invoice settings. Shared by every invoice-rendering entry point
   * (PDF, text, ...) so the lookup and shop-scoping logic exists exactly once.
   *
   * @param purchaseId the purchase ID
   * @param shopId the shop ID the purchase must belong to
   * @return the purchase, its shop, and the shop's invoice settings
   * @throws ResourceNotFoundException if the purchase or shop cannot be found
   * @throws ValidationException if the purchase does not belong to {@code shopId}
   */
  /**
   * How the goods are packed, as a trade bill's PACK column states it.
   *
   * <p>Built from the pack the stock was registered in: a hundred and twenty pieces to a box
   * reads "1X120", two hundred millilitres to a bottle "1X200 ML". The unit is stated only when
   * it is a measure - a count of pieces is what "1X120" already means, and printing "1X120 PCS"
   * spends four characters of a column the bill can barely afford.
   */
  private static String packLabel(Inventory inventory) {
    if (inventory.getUnitConversions() == null
        || inventory.getUnitConversions().getFactor() == null) {
      return null;
    }
    String label = "1X" + inventory.getUnitConversions().getFactor();
    String base = inventory.getBaseUnit();
    if (StringUtils.hasText(base) && !"PCS".equalsIgnoreCase(base.trim())) {
      label = label + " " + base.trim().toUpperCase();
    }
    return label;
  }

  private PurchaseInvoiceContext loadAndValidate(String purchaseId, String shopId) {
    Purchase purchase = purchaseRepository.findById(purchaseId)
        .orElseThrow(() -> new ResourceNotFoundException("Purchase", "id", purchaseId));

    if (!shopId.equals(purchase.getShopId())) {
      throw new ValidationException("Purchase does not belong to the specified shop");
    }

    if (DocumentTypes.isEstimate(purchase)) {
      estimateInventoryPolicy.assertPrintable(purchase);
    }

    Shop shop = shopRepository.findById(purchase.getShopId())
        .orElseThrow(() -> new ResourceNotFoundException("Shop", "shopId", purchase.getShopId()));

    var settings = invoiceSettingsService.getOrDefaultForShop(shopId);
    return new PurchaseInvoiceContext(purchase, shop, settings);
  }

  /** Purchase, shop, and invoice settings resolved and shop-validated by {@link #loadAndValidate}. */
  private record PurchaseInvoiceContext(
      Purchase purchase,
      Shop shop,
      ShopInvoiceSettingsDocument settings) {}

  /** What each voucher on the bill took off, added up over its lines. */
  static List<GenerateInvoiceRequest.VoucherLine> voucherLines(Purchase purchase) {
    Map<String, BigDecimal> byCode = new LinkedHashMap<>();
    if (purchase.getItems() != null) {
      for (PurchaseItem item : purchase.getItems()) {
        if (item.getVoucherCode() != null && item.getTotalBeforeVoucher() != null) {
          byCode.merge(item.getVoucherCode(),
              item.getTotalBeforeVoucher().subtract(item.getTotalAmount()), BigDecimal::add);
        }
      }
    }
    return byCode.entrySet().stream()
        .filter(e -> e.getValue().signum() > 0)
        .map(e -> new GenerateInvoiceRequest.VoucherLine(e.getKey(), e.getValue()))
        .toList();
  }

  /** Food goes to the table, so nobody listens for a token. A Shop QR bill without a table is labelled by its token. */
  private static boolean isServedAtTable(Purchase purchase) {
    return StringUtils.hasText(purchase.getTableLabel())
        && !purchase.getTableLabel().equals("Token " + purchase.getTokenNo());
  }

  /**
   * Build GenerateInvoiceRequest from Purchase, Shop, and shop invoice settings.
   * Visibility flags control template display; data is always populated when available.
   */
  private GenerateInvoiceRequest buildGenerateInvoiceRequest(
      Purchase purchase,
      Shop shop,
      ShopInvoiceSettingsDocument settings) {
    GenerateInvoiceRequest request = new GenerateInvoiceRequest();
    BillingMode billingMode = purchase.getBillingMode() != null ? purchase.getBillingMode() : BillingMode.REGULAR;
    request.setBillingMode(billingMode.name());
    boolean isEstimateDoc =
        purchase.getDocumentType()
            == com.inventory.product.domain.model.enums.DocumentType.ESTIMATE;
    // Estimate chrome: Scan & Sell estimates OR BASIC bills — same template settings
    boolean estimateChrome = isEstimateDoc || billingMode == BillingMode.BASIC;
    request.setDocumentType(estimateChrome ? "ESTIMATE" : "SALE");

    var fields =
        estimateChrome
            ? invoiceSettingsService.fieldsForMode(settings, BillingMode.BASIC)
            : invoiceSettingsService.fieldsForMode(settings, billingMode);
    invoiceSettingsService.applyVisibility(request, fields);
    request.setFooterNote(settings.getFooterNote() != null ? settings.getFooterNote() : "");
    if (estimateChrome) {
      // Shared estimate template: tax only when the bill's products are REGULAR (GST)
      request.setShowTaxDetails(billingMode == BillingMode.REGULAR);
    }
    if (isEstimateDoc) {
      // Open quotes never show payment — BASIC completed sales still honor settings
      request.setShowPaymentMethod(false);
      request.setShowCashReceived(false);
    }

    // Invoice / estimate number
    if (isEstimateDoc && StringUtils.hasText(purchase.getEstimateNo())) {
      request.setInvoiceNo(purchase.getEstimateNo());
    } else {
      request.setInvoiceNo(purchase.getInvoiceNo() != null ? purchase.getInvoiceNo() : "");
    }
    request.setTokenNo(isServedAtTable(purchase) ? null : purchase.getTokenNo());
    Instant dateSource =
        purchase.getSoldAt() != null
            ? purchase.getSoldAt()
            : (purchase.getUpdatedAt() != null ? purchase.getUpdatedAt() : purchase.getCreatedAt());
    if (dateSource != null) {
      LocalDateTime soldAt = LocalDateTime.ofInstant(dateSource, ZoneId.of("Asia/Kolkata"));
      request.setInvoiceDate(soldAt.format(DateTimeFormatter.ofPattern("dd-MM-yyyy")));
      request.setInvoiceTime(soldAt.format(DateTimeFormatter.ofPattern("hh:mm a")));
    }

    // Shop/Seller information (always populate; templates honor show* flags)
    request.setShopName(shop.getName() != null ? shop.getName() : "");
    if (shop.getLocation() != null) {
      List<String> addressParts = new ArrayList<>();
      if (shop.getLocation().getPrimaryAddress() != null) {
        addressParts.add(shop.getLocation().getPrimaryAddress());
      }
      if (shop.getLocation().getSecondaryAddress() != null) {
        addressParts.add(shop.getLocation().getSecondaryAddress());
      }
      if (shop.getLocation().getCity() != null) {
        addressParts.add(shop.getLocation().getCity());
      }
      if (shop.getLocation().getState() != null) {
        addressParts.add(shop.getLocation().getState());
      }
      if (shop.getLocation().getPin() != null) {
        addressParts.add(shop.getLocation().getPin());
      }
      request.setShopAddress(String.join(", ", addressParts));
      if (shop.getLocation().getState() != null && !shop.getLocation().getState().isEmpty()) {
        request.setPlaceOfSupply(shop.getLocation().getState());
      }
    }
    request.setShopDlNo(shop.getDlNo());
    request.setShopFssai(shop.getFssai());
    request.setShopGstin(shop.getGstinNo());
    request.setShopPhone(shop.getContactPhone());
    request.setShopEmail(shop.getContactEmail());
    request.setShopTagline(shop.getTagline());
    String shopPan = shop.getPanNo();
    if ((shopPan == null || shopPan.isEmpty())
        && shop.getGstinNo() != null
        && shop.getGstinNo().length() >= 12) {
      shopPan = shop.getGstinNo().substring(2, 12);
    }
    request.setShopPan(shopPan);

    // Customer/Buyer information
    if (purchase.getCustomerId() != null && !purchase.getCustomerId().isEmpty()) {
      Optional<Customer> customerOpt = customerService.getCustomerById(purchase.getCustomerId());
      if (customerOpt.isPresent()) {
        Customer customer = customerOpt.get();
        if (customer.isGeneralCustomer()) {
          String overlay = PurchaseCustomerRequests.sanitizedDisplayName(purchase.getCustomerName());
          if (overlay != null) {
            request.setCustomerName(overlay);
          }
        } else {
          request.setCustomerName(customer.getName());
          request.setCustomerAddress(customer.getAddress());
          request.setCustomerDlNo(customer.getDlNo());
          request.setCustomerGstin(customer.getGstin());
          request.setCustomerPan(customer.getPan());
          request.setCustomerPhone(customer.getPhone());
          request.setCustomerEmail(customer.getEmail());
        }
      }
    } else if (purchase.getCustomerName() != null && !purchase.getCustomerName().isEmpty()) {
      String overlay = PurchaseCustomerRequests.sanitizedDisplayName(purchase.getCustomerName());
      if (overlay != null) {
        request.setCustomerName(overlay);
      }
    }

    List<InvoiceItem> invoiceItems = new ArrayList<>();
    if (purchase.getItems() != null) {
      // Every line's lot and its vertical fields, read once for the bill (product and pricing are
      // filled in by the repository's read aspects in one batch each), not four reads per line.
      List<String> lotIds = new ArrayList<>();
      for (PurchaseItem line : purchase.getItems()) {
        lotIds.add(line.getInventoryId());
      }
      DocumentLots.Loaded lots = documentLots.load(lotIds);
      for (PurchaseItem purchaseItem : purchase.getItems()) {
        InvoiceItem invoiceItem = new InvoiceItem();
        invoiceItem.setQuantity(purchaseItem.getQuantity());
        invoiceItem.setName(purchaseItem.getName());
        invoiceItem.setExtras(purchaseItem.extraNames());
        invoiceItem.setMaximumRetailPrice(purchaseItem.getMaximumRetailPrice());
        // A line sold at MRP prints its rate with the GST inside it taken out, as every other
        // line's rate already is: the RATE column is the taxable price, and the GST is stated
        // beneath the lines rather than left hidden in the rate.
        invoiceItem.setPriceToRetail(SaleTaxBreakdown.taxableRate(purchaseItem));
        invoiceItem.setDiscount(purchaseItem.getDiscount());
        invoiceItem.setSaleAdditionalDiscount(purchaseItem.getSaleAdditionalDiscount());
        invoiceItem.setTotalAmount(purchaseItem.getTotalAmount());
        invoiceItem.setCgst(purchaseItem.getCgst());
        invoiceItem.setSgst(purchaseItem.getSgst());
        invoiceItem.setGstPercent(sumTaxRates(purchaseItem.getCgst(), purchaseItem.getSgst()));
        invoiceItem.setInventoryId(purchaseItem.getInventoryId());
        invoiceItem.setSchemePayFor(purchaseItem.getSchemePayFor());
        invoiceItem.setSchemeFree(purchaseItem.getSchemeFree());
        // A percentage scheme on the line normalises pay-for/free away, so without this the
        // SCHEME column had nothing to print and fell through to the lot - which a line with no
        // inventoryId does not have either, leaving the column blank on a sale that had a scheme.
        if (purchaseItem.getSchemeType() == SchemeType.PERCENTAGE
            && purchaseItem.getSchemePercentage() != null
            && purchaseItem.getSchemePercentage().signum() > 0) {
          invoiceItem.setSchemePercentage(purchaseItem.getSchemePercentage());
        }
        // The line's own HSN, before the lot is consulted. Everything printed in
        // the tax columns used to come from the lot alone, so a line whose lot is
        // gone -- stock sold out, or a migrated sale that never pointed at one --
        // printed an empty HSN on a tax invoice. Where the line states its HSN,
        // that is what was charged and what belongs on the bill.
        invoiceItem.setHsn(purchaseItem.getHsn());
        invoiceItem.setBatchNo(purchaseItem.getBatchNo());
        invoiceItem.setCompanyName(purchaseItem.getCompanyName());
        invoiceItem.setExpiryDate(purchaseItem.getExpiryDate());

        if (purchaseItem.getInventoryId() != null) {
          Optional<Inventory> inventoryOpt = lots.lot(purchaseItem.getInventoryId());
          if (inventoryOpt.isPresent()) {
            Inventory inventory = inventoryOpt.get();
            Map<String, Object> extensionFields = lots.extensionFields(inventory);
            if (!StringUtils.hasText(invoiceItem.getHsn())) {
              invoiceItem.setHsn(inventory.getHsn());
            }
            if (!StringUtils.hasText(invoiceItem.getCompanyName())) {
              invoiceItem.setCompanyName(inventory.getCompanyName());
            }
            if (!StringUtils.hasText(invoiceItem.getBatchNo())) {
              invoiceItem.setBatchNo(VerticalFieldsReader.batchNoFrom(extensionFields));
            }
            invoiceItem.setPack(packLabel(inventory));
            if (inventory.getSchemeType() == SchemeType.PERCENTAGE
                && inventory.getSchemePercentage() != null
                && inventory.getReceivedCount() != null
                && inventory.getSchemePercentage().signum() > 0) {
              BigDecimal pct = inventory.getSchemePercentage();
              int effectiveFree = pct.multiply(inventory.getReceivedCount())
                  .divide(BigDecimal.valueOf(100).add(pct), 0, RoundingMode.HALF_UP).intValue();
              invoiceItem.setScheme(effectiveFree);
            } else if (inventory.getSchemePayFor() != null && inventory.getSchemeFree() != null) {
              invoiceItem.setScheme(inventory.getSchemeFree());
            } else {
              invoiceItem.setScheme(inventory.getScheme());
            }
            if (!StringUtils.hasText(invoiceItem.getExpiryDate())
                && VerticalFieldsReader.expiryDateFrom(extensionFields) != null) {
              LocalDateTime expiryDateTime =
                  LocalDateTime.ofInstant(
                      VerticalFieldsReader.expiryDateFrom(extensionFields),
                      ZoneId.of("Asia/Kolkata"));
              invoiceItem.setExpiryDate(expiryDateTime.format(DateTimeFormatter.ofPattern("MM/yy")));
            }
          }
        }

        invoiceItems.add(invoiceItem);
      }
    }
    request.setItems(invoiceItems);

    BigDecimal totalMRPAmount = BigDecimal.ZERO;
    for (InvoiceItem item : invoiceItems) {
      if (item.getMaximumRetailPrice() != null && item.getQuantity() != null) {
        totalMRPAmount = totalMRPAmount.add(item.getMaximumRetailPrice().multiply(item.getQuantity()));
      }
    }
    request.setTotalMRPAmount(totalMRPAmount);

    request.setSubTotal(purchase.getSubTotal() != null ? purchase.getSubTotal() : BigDecimal.ZERO);
    request.setDiscountTotal(purchase.getDiscountTotal() != null ? purchase.getDiscountTotal() : BigDecimal.ZERO);
    request.setSaleAdditionalDiscountTotal(purchase.getSaleAdditionalDiscountTotal() != null ? purchase.getSaleAdditionalDiscountTotal() : BigDecimal.ZERO);
    request.setSgstAmount(purchase.getSgstAmount() != null ? purchase.getSgstAmount() : BigDecimal.ZERO);
    request.setCgstAmount(purchase.getCgstAmount() != null ? purchase.getCgstAmount() : BigDecimal.ZERO);
    request.setIgstAmount(purchase.getIgstAmount() != null ? purchase.getIgstAmount() : BigDecimal.ZERO);
    request.setTaxTotal(purchase.getTaxTotal() != null ? purchase.getTaxTotal() : BigDecimal.ZERO);
    // Whether the sale crossed a state border was decided at checkout and stored on it; every
    // template reads this one flag rather than inferring it from the amounts.
    request.setInterstate(Boolean.TRUE.equals(purchase.getInterstate()));
    // The footer is worked from the lines, the way GSTR-1 reads the same sale, rather than
    // copied from the header. Bills saved before tax was taken out of MRP carry a header that
    // states no tax on those lines and a subtotal that still holds it; the lines do not. On an
    // interstate sale each rate's tax is IGST.
    // The shop's charges and the GST on them, as the bill was completed (an open estimate reads
    // the shop's current choice, the way checkout does).
    SaleChargeChoices.Resolved chargeChoice = SaleChargeChoices.resolve(
        purchase, shop, CheckoutUtils.isTaxApplicable(purchase.getBillingMode()));
    SaleChargeGst.Result chargeGst = SaleChargeGst.compute(
        SaleChargeLines.of(purchase.getItems()),
        chargeChoice.taxApplicable(), Boolean.TRUE.equals(purchase.getInterstate()),
        purchase.getDeliveryCharge(), chargeChoice.delivery(),
        purchase.getOtherCharges(), chargeChoice.other());
    // Only what is on the invoice prints; a charge recorded only is the shop's own note.
    request.setDeliveryCharge(
        ChargeGst.onInvoiceAmount(purchase.getDeliveryCharge(), chargeChoice.delivery()));
    request.setVoucherLines(voucherLines(purchase));
    request.setOtherCharges(
        ChargeGst.onInvoiceAmount(purchase.getOtherCharges(), chargeChoice.other()));

    SaleTaxBreakdown.of(purchase).ifPresent(summary -> {
      request.setSubTotal(summary.getSubTotal());
      request.setSaleAdditionalDiscountTotal(summary.getAdditionalDiscount());
      List<InvoiceTaxRateRow> rows = new ArrayList<>(summary.getRates().stream()
          .map(row -> new InvoiceTaxRateRow(row.getCgstPercent(), row.getSgstPercent(),
              row.getTaxableValue(), row.getCgstAmount(), row.getSgstAmount(), row.getIgstAmount(),
              row.getCgstPercent().add(row.getSgstPercent())))
          .toList());
      // The GST on the charges joins the rate it was charged at, so the footer's rows add up to
      // the tax the customer actually paid.
      for (SaleChargeGst.Line charge : chargeGst.lines()) {
        InvoiceTaxRateRow row = rows.stream()
            .filter(r -> r.getIgstPercent().compareTo(charge.ratePct()) == 0)
            .findFirst()
            .orElseGet(() -> {
              BigDecimal half = charge.ratePct().divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
              InvoiceTaxRateRow fresh = new InvoiceTaxRateRow(half, half, BigDecimal.ZERO,
                  BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, charge.ratePct());
              rows.add(fresh);
              return fresh;
            });
        row.setTaxableValue(row.getTaxableValue().add(charge.taxable()));
        row.setCgstAmount(row.getCgstAmount().add(charge.cgst()));
        row.setSgstAmount(row.getSgstAmount().add(charge.sgst()));
        row.setIgstAmount(row.getIgstAmount().add(charge.igst()));
      }
      request.setTaxRateRows(rows);
      request.setSgstAmount(summary.getSgstTotal().add(chargeGst.sgst()));
      request.setCgstAmount(summary.getCgstTotal().add(chargeGst.cgst()));
      request.setIgstAmount(summary.getIgstTotal().add(chargeGst.igst()));
      request.setTaxTotal(
          summary.getSgstTotal().add(summary.getCgstTotal()).add(summary.getIgstTotal())
              .add(chargeGst.tax()));
    });

    if (!invoiceItems.isEmpty()) {
      InvoiceItem firstItem = invoiceItems.get(0);
      if (firstItem.getSgst() != null && !firstItem.getSgst().trim().isEmpty()) {
        try {
          request.setSgstPercent(new BigDecimal(firstItem.getSgst().trim()));
        } catch (NumberFormatException e) {
          request.setSgstPercent(BigDecimal.valueOf(2.5));
        }
      } else {
        request.setSgstPercent(BigDecimal.valueOf(2.5));
      }
      if (firstItem.getCgst() != null && !firstItem.getCgst().trim().isEmpty()) {
        try {
          request.setCgstPercent(new BigDecimal(firstItem.getCgst().trim()));
        } catch (NumberFormatException e) {
          request.setCgstPercent(BigDecimal.valueOf(2.5));
        }
      } else {
        request.setCgstPercent(BigDecimal.valueOf(2.5));
      }
    } else {
      request.setSgstPercent(BigDecimal.valueOf(2.5));
      request.setCgstPercent(BigDecimal.valueOf(2.5));
    }

    BigDecimal grandTotal = purchase.getGrandTotal() != null ? purchase.getGrandTotal() : BigDecimal.ZERO;
    // The additional discount is what comes off the subtotal. The trade discount is the gap
    // between MRP and rate, already inside the subtotal, so subtracting it misstated round-off.
    BigDecimal calculatedTotal = request.getSubTotal()
        .subtract(request.getSaleAdditionalDiscountTotal())
        .add(nz(request.getDeliveryCharge()))
        .add(nz(request.getOtherCharges()))
        .add(request.getTaxTotal());
    request.setRoundOff(grandTotal.subtract(calculatedTotal));
    request.setGrandTotal(grandTotal);
    request.setTotalAmountSaved(totalMRPAmount.subtract(grandTotal));

    request.setPaymentMethod(purchase.getPaymentMethod());
    request.setCashAmount(purchase.getCashAmount());
    request.setOnlineAmount(purchase.getOnlineAmount());
    request.setCreditAmount(purchase.getCreditAmount());
    request.setCashReceived(purchase.getCashReceived());
    request.setChangeReturned(purchase.getChangeReturned());
    request.setAmountInWords(AmountToWordsConverter.convertAmountToWords(grandTotal));
    request.setSoldAt(purchase.getSoldAt());

    return request;
  }

  private static BigDecimal nz(BigDecimal v) {
    return v == null ? BigDecimal.ZERO : v;
  }

  private static BigDecimal sumTaxRates(String cgst, String sgst) {
    BigDecimal total = BigDecimal.ZERO;
    total = total.add(parseTaxRate(cgst));
    total = total.add(parseTaxRate(sgst));
    return total;
  }

  private static BigDecimal parseTaxRate(String rate) {
    if (rate == null || rate.isBlank()) {
      return BigDecimal.ZERO;
    }
    try {
      return new BigDecimal(rate.trim());
    } catch (NumberFormatException e) {
      return BigDecimal.ZERO;
    }
  }
}

