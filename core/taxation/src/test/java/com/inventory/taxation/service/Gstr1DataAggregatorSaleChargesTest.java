package com.inventory.taxation.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ChargeGst;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.RefundRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.api.SaleChargeGst;
import com.inventory.taxation.domain.model.GstHsnLine;
import com.inventory.taxation.domain.model.GstInvoiceLine;
import com.inventory.taxation.domain.gstr1.Gstr1ReportContext;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.domain.repository.CustomerRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * GSTR-1 declares the GST a sale charged on its delivery / other charges: with the goods' rate
 * rows, and in the HSN summary under the goods' HSN (items' rates) or the service code (fixed).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Gstr1DataAggregatorSaleChargesTest {

  @Mock private PurchaseRepository purchaseRepository;
  @Mock private RefundRepository refundRepository;
  @Mock private ShopRepository shopRepository;
  @Mock private CustomerRepository customerRepository;
  @Mock private InventoryRepository inventoryRepository;
  @Mock private HsnSacCatalog hsnSacCatalog;
  @InjectMocks private Gstr1DataAggregator aggregator;

  private final Shop shop = new Shop();
  private final List<Purchase> purchases = new ArrayList<>();
  private final List<Customer> customers = new ArrayList<>();

  @BeforeEach
  void setUp() {
    shop.setGstinNo("10AFBPL7000H1Z8");
    when(shopRepository.findById("s1")).thenReturn(Optional.of(shop));
    when(purchaseRepository.findCompletedPurchasesInPeriod(eq("s1"), any(), any(), any()))
        .thenReturn(purchases);
    when(refundRepository.findByShopIdAndCreatedAtInPeriod(eq("s1"), any(), any()))
        .thenReturn(List.of());
    when(customerRepository.findAllById(any())).thenReturn(customers);
    when(inventoryRepository.findByIdIn(any())).thenReturn(List.of());
    when(hsnSacCatalog.descriptionFor(anyString())).thenReturn(Optional.empty());
  }

  /** A line priced before tax: price × qty is its taxable value, totalAmount the gross. */
  private static PurchaseItem item(String hsn, String halfGst, String price, int qty) {
    PurchaseItem item = new PurchaseItem();
    item.setHsn(hsn);
    item.setName("item " + hsn);
    item.setQuantity(BigDecimal.valueOf(qty));
    item.setPriceToRetail(new BigDecimal(price));
    item.setMaximumRetailPrice(new BigDecimal(price).multiply(BigDecimal.valueOf(2)));
    item.setCgst(halfGst);
    item.setSgst(halfGst);
    BigDecimal rate = new BigDecimal(halfGst).multiply(BigDecimal.valueOf(2));
    BigDecimal taxable = new BigDecimal(price).multiply(BigDecimal.valueOf(qty));
    item.setTotalAmount(taxable.add(taxable.multiply(rate).divide(BigDecimal.valueOf(100))));
    return item;
  }

  private Purchase sale(String id, boolean interstate, PurchaseItem... items) {
    Customer customer = new Customer();
    customer.setId("c-" + id);
    customer.setName("Buyer " + id);
    customer.setGstin("10ATAPK0829J1Z5");
    customers.add(customer);
    Purchase purchase = new Purchase();
    purchase.setId(id);
    purchase.setInvoiceNo(id);
    purchase.setCustomerId(customer.getId());
    purchase.setInterstate(interstate);
    purchase.setSoldAt(Instant.parse("2026-12-06T06:00:00Z"));
    purchase.setItems(List.of(items));
    purchases.add(purchase);
    return purchase;
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual),
        "expected " + expected + " but was " + actual);
  }

  @Test
  void deliveryAtTheItemsRatesJoinsTheGoodsRowAndHsn() {
    Purchase sale = sale("T1", false, item("1902", "9", "1000", 1));
    sale.setDeliveryCharge(new BigDecimal("50"));
    sale.setDeliveryChargeGst(ChargeGst.itemRates());
    sale.setGrandTotal(new BigDecimal("1239"));

    Gstr1ReportContext ctx = aggregator.buildContext("s1", "2026-12");

    List<GstInvoiceLine> rows = ctx.getB2bLines();
    assertEquals(1, rows.size(), "one 18 % row carries goods and delivery");
    assertMoney("1050.00", rows.get(0).getTaxableValue());
    assertMoney("94.50", rows.get(0).getCentralTaxAmount());
    assertMoney("94.50", rows.get(0).getStateTaxAmount());

    List<GstHsnLine> hsn = ctx.getHsnB2bLines();
    assertEquals(1, hsn.size(), "the delivery share sits under the goods' HSN");
    assertEquals("1902", hsn.get(0).getHsn());
    assertMoney("1050.00", hsn.get(0).getTaxableValue());
    assertMoney("1", hsn.get(0).getTotalQuantity());
  }

  @Test
  void aFixedRateChargeIsItsOwnRateRowUnderTheServiceCode() {
    Purchase sale = sale("T2", false, item("2501", "0", "500", 1));
    sale.setOtherCharges(new BigDecimal("100"));
    sale.setOtherChargesGst(ChargeGst.fixed(18));
    sale.setGrandTotal(new BigDecimal("618"));

    Gstr1ReportContext ctx = aggregator.buildContext("s1", "2026-12");

    List<GstInvoiceLine> rows = ctx.getB2bLines();
    assertEquals(2, rows.size(), "0 % goods and an 18 % charge");
    GstInvoiceLine charge = rows.stream().filter(r -> "18".equals(r.getApplicableTaxPct())).findFirst().orElseThrow();
    assertMoney("100.00", charge.getTaxableValue());
    assertMoney("9.00", charge.getCentralTaxAmount());

    assertTrue(ctx.getHsnB2bLines().stream().anyMatch(h -> SaleChargeGst.OTHER_SAC.equals(h.getHsn())
        && h.getTaxableValue().compareTo(new BigDecimal("100.00")) == 0
        && h.getTotalQuantity().signum() == 0));
  }

  @Test
  void interstateChargeIsIgstAndAnOldSaleWithoutChoicesIsUntouched() {
    Purchase igst = sale("T3", true, item("1902", "9", "1000", 1));
    igst.setDeliveryCharge(new BigDecimal("50"));
    igst.setDeliveryChargeGst(ChargeGst.itemRates());
    igst.setGrandTotal(new BigDecimal("1239"));
    Purchase old = sale("T4", false, item("1902", "9", "1000", 1));
    old.setGrandTotal(new BigDecimal("1180"));

    Gstr1ReportContext ctx = aggregator.buildContext("s1", "2026-12");

    GstInvoiceLine t3 = ctx.getB2bLines().stream().filter(r -> "T3".equals(r.getInvoiceNo())).findFirst().orElseThrow();
    assertMoney("189.00", t3.getIntegratedTaxAmount());
    assertMoney("0", t3.getCentralTaxAmount());
    GstInvoiceLine t4 = ctx.getB2bLines().stream().filter(r -> "T4".equals(r.getInvoiceNo())).findFirst().orElseThrow();
    assertMoney("1000.00", t4.getTaxableValue());
    assertMoney("90.00", t4.getCentralTaxAmount());
  }
}
