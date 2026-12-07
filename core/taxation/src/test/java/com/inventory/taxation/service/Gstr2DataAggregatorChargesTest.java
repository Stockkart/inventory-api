package com.inventory.taxation.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.gst.SupplyPlacement;
import com.inventory.pricing.api.PricingLookup;
import com.inventory.pricing.api.PricingView;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.VendorPurchaseInvoice;
import com.inventory.product.domain.model.VendorPurchaseInvoiceLine;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.domain.repository.VendorPurchaseInvoiceRepository;
import com.inventory.product.domain.repository.VendorPurchaseReturnRepository;
import com.inventory.taxation.domain.gstr2.Gstr2B2bLine;
import com.inventory.taxation.domain.gstr2.Gstr2ReportContext;
import com.inventory.taxation.domain.model.GstHsnLine;
import com.inventory.user.domain.model.Vendor;
import com.inventory.user.domain.repository.VendorRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/** GST charged on shipping and other charges is input credit, reported like the goods'. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Gstr2DataAggregatorChargesTest {

  @Mock private InventoryRepository inventoryRepository;
  @Mock private ProductRepository productRepository;
  @Mock private VendorRepository vendorRepository;
  @Mock private PricingLookup pricingLookup;
  @Mock private ShopRepository shopRepository;
  @Mock private VendorPurchaseReturnRepository vendorPurchaseReturnRepository;
  @Mock private VendorPurchaseInvoiceRepository vendorPurchaseInvoiceRepository;
  @Mock private SupplyPlacement supplyPlacement;
  @InjectMocks private Gstr2DataAggregator aggregator;

  private final VendorPurchaseInvoice invoice = new VendorPurchaseInvoice();

  @BeforeEach
  void setUp() {
    Shop shop = new Shop();
    shop.setGstinNo("29ABCDE1234F1Z5");
    when(shopRepository.findById("s1")).thenReturn(Optional.of(shop));

    Vendor vendor = new Vendor();
    vendor.setId("v1");
    vendor.setName("Agarwal Traders");
    vendor.setGstinUin("29AAACA1234A1Z5");
    when(vendorRepository.findAllById(anyIterable())).thenReturn(List.of(vendor));

    Inventory lot = new Inventory();
    lot.setId("lot-1");
    lot.setProductId("p1");
    lot.setPricingId("pr-1");
    when(inventoryRepository.findAllById(anyIterable())).thenReturn(List.of(lot));
    when(inventoryRepository.findByShopIdAndCreatedAtInPeriod(anyString(), any(), any()))
        .thenReturn(List.of());
    Product product = new Product();
    product.setId("p1");
    product.setHsn("3004");
    when(productRepository.findAllById(anyIterable())).thenReturn(List.of(product));
    when(pricingLookup.findAllById(anyIterable())).thenReturn(List.of(PricingView.builder()
        .id("pr-1").costPrice(new BigDecimal("1000")).cgst("9").sgst("9").build()));
    when(vendorPurchaseReturnRepository.findByShopIdAndCreatedAtInPeriod(anyString(), any(), any()))
        .thenReturn(List.of());

    VendorPurchaseInvoiceLine line = new VendorPurchaseInvoiceLine();
    line.setLineIndex(0);
    line.setInventoryId("lot-1");
    line.setCount(10);
    line.setCostPrice(new BigDecimal("1000"));
    invoice.setId("i1");
    invoice.setShopId("s1");
    invoice.setVendorId("v1");
    invoice.setInvoiceNo("A1");
    invoice.setInvoiceDate(Instant.parse("2026-11-10T00:00:00Z"));
    invoice.setInterstate(false);
    invoice.setLines(List.of(line));
    when(vendorPurchaseInvoiceRepository.findByShopIdAndInvoiceDateInPeriod(
        anyString(), any(), any())).thenReturn(List.of(invoice));
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual),
        "expected " + expected + " but was " + actual);
  }

  private Map<String, GstHsnLine> hsnRows(Gstr2ReportContext context) {
    return context.getHsnLines().stream()
        .collect(Collectors.toMap(GstHsnLine::getHsn, row -> row));
  }

  @Test
  void withoutChargeGstTheReturnIsAsBefore() {
    invoice.setShippingCharge(new BigDecimal("500"));

    Gstr2ReportContext context = aggregator.buildContext("s1", "2026-11");

    Gstr2B2bLine row = context.getB2bLines().get(0);
    assertEquals(1, context.getB2bLines().size());
    assertMoney("10000", row.getTaxableValue());
    assertMoney("900", row.getAvailedItcCentral());
    assertMoney("900", row.getAvailedItcStateUt());
    assertEquals(1, context.getHsnLines().size());
  }

  @Test
  void shippingAtTheItemsRateJoinsTheItemsRowAndItsHsn() {
    invoice.setShippingCharge(new BigDecimal("500"));
    invoice.setShippingGst(ChargeGst.itemRates());

    Gstr2ReportContext context = aggregator.buildContext("s1", "2026-11");

    assertEquals(1, context.getB2bLines().size());
    Gstr2B2bLine row = context.getB2bLines().get(0);
    assertMoney("10500", row.getTaxableValue());
    assertMoney("945", row.getAvailedItcCentral());
    assertMoney("945", row.getAvailedItcStateUt());
    GstHsnLine hsn = hsnRows(context).get("3004");
    assertMoney("10500", hsn.getTaxableValue());
    assertMoney("10", hsn.getTotalQuantity());
  }

  @Test
  void aFixedRateChargeIsItsOwnRateRowAndShippingGoesUnderTheTransportSac() {
    invoice.setShippingCharge(new BigDecimal("500"));
    invoice.setShippingGst(ChargeGst.fixed(5));

    Gstr2ReportContext context = aggregator.buildContext("s1", "2026-11");

    assertEquals(2, context.getB2bLines().size());
    Gstr2B2bLine fivePct = context.getB2bLines().stream()
        .filter(l -> l.getRate().compareTo(new BigDecimal("5")) == 0).findFirst().orElseThrow();
    assertMoney("500", fivePct.getTaxableValue());
    assertMoney("12.50", fivePct.getAvailedItcCentral());
    assertMoney("12.50", fivePct.getAvailedItcStateUt());
    GstHsnLine sac = hsnRows(context).get("9965");
    assertMoney("500", sac.getTaxableValue());
    assertMoney("0", sac.getTotalQuantity());
  }
}
