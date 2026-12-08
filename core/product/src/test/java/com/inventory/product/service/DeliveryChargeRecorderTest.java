package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ChargeGst;
import com.inventory.pricing.api.InventoryPricing;
import com.inventory.pricing.api.PricingView;
import com.inventory.product.domain.model.VendorPurchaseInvoice;
import com.inventory.product.domain.model.VendorPurchaseInvoiceLine;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeliveryChargeRecorderTest {

  @Mock private PurchaseTaxRecorder purchaseTaxRecorder;
  @Mock private InventoryPricing inventoryPricing;

  private DeliveryChargeRecorder recorder;
  private final VendorPurchaseInvoice invoice = new VendorPurchaseInvoice();
  private final List<VendorPurchaseInvoiceLine> lines = new ArrayList<>();
  private final Map<String, PricingView> pricingByInventoryId = new HashMap<>();

  @BeforeEach
  void setUp() {
    recorder = new DeliveryChargeRecorder(purchaseTaxRecorder, inventoryPricing);
    invoice.setLines(lines);
    when(purchaseTaxRecorder.pricingByInventoryId(any())).thenReturn(pricingByInventoryId);
    when(purchaseTaxRecorder.isInterstate(any())).thenReturn(false);
  }

  /** A line of one unit at {@code cost}, taxed at {@code halfGst} CGST + {@code halfGst} SGST. */
  private void line(String cost, String halfGst) {
    int i = lines.size();
    VendorPurchaseInvoiceLine line = new VendorPurchaseInvoiceLine();
    line.setLineIndex(i);
    line.setCount(1);
    line.setCostPrice(new BigDecimal(cost));
    line.setInventoryId("inv-" + i);
    lines.add(line);
    pricingByInventoryId.put(
        "inv-" + i,
        PricingView.builder()
            .id("pr-" + i)
            .costPrice(new BigDecimal(cost))
            .cgst(halfGst)
            .sgst(halfGst)
            .build());
  }

  @SuppressWarnings("unchecked")
  private Map<String, BigDecimal> written() {
    ArgumentCaptor<Map<String, BigDecimal>> captor = ArgumentCaptor.forClass(Map.class);
    verify(inventoryPricing).setDeliveryCharges(captor.capture());
    return captor.getValue();
  }

  private static void assertShare(String expected, BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual), "was " + actual);
  }

  @Test
  void fixedGstIsAddedBeforeSplitting() {
    line("1000", "9");
    line("1000", "9");
    invoice.setShippingCharge(new BigDecimal("200"));
    invoice.setShippingGst(ChargeGst.fixed(18));

    recorder.record(invoice);

    assertShare("118.00", written().get("pr-0"));
    assertShare("118.00", written().get("pr-1"));
  }

  @Test
  void itemRatesGstFollowsTheLinesRates() {
    line("10000", "2.5");
    line("10000", "9");
    invoice.setShippingCharge(new BigDecimal("200"));
    invoice.setShippingGst(ChargeGst.itemRates());

    recorder.record(invoice);

    // 100 at 5% + 100 at 18% = 23 of GST, so 223 shared equally.
    assertShare("111.50", written().get("pr-0"));
    assertShare("111.50", written().get("pr-1"));
  }

  @Test
  void recordedOnlyDeliveryIsStillSplit() {
    line("1000", "9");
    line("1000", "9");
    invoice.setShippingCharge(new BigDecimal("200"));
    invoice.setShippingGst(ChargeGst.offInvoice());

    recorder.record(invoice);

    assertShare("100.00", written().get("pr-0"));
    assertShare("100.00", written().get("pr-1"));
  }

  @Test
  void oddAmountsRoundDownAndTheLastLineTakesTheRest() {
    line("1000", "9");
    line("1000", "9");
    line("1000", "9");
    invoice.setShippingCharge(new BigDecimal("200"));

    recorder.record(invoice);

    assertShare("66.66", written().get("pr-0"));
    assertShare("66.66", written().get("pr-1"));
    assertShare("66.68", written().get("pr-2"));
  }

  @Test
  void noShippingClearsTheShares() {
    line("1000", "9");
    line("1000", "9");
    invoice.setShippingCharge(BigDecimal.ZERO);

    recorder.record(invoice);

    assertNull(written().get("pr-0"));
    assertNull(written().get("pr-1"));
    assertEquals(2, written().size());
  }

  @Test
  void aLineWithoutPricingStillCountsInTheDivisor() {
    line("1000", "9");
    line("1000", "9");
    pricingByInventoryId.remove("inv-1");
    invoice.setShippingCharge(new BigDecimal("200"));

    recorder.record(invoice);

    assertEquals(1, written().size());
    assertShare("100.00", written().get("pr-0"));
  }

  @Test
  void aWriteFailureReachesTheCaller() {
    // Inside the stock-in transaction a failed write aborts it; swallowing it would only move the
    // failure to the next write with the real cause hidden (AGENTS.md P8).
    line("1000", "9");
    invoice.setShippingCharge(new BigDecimal("200"));
    doThrow(new IllegalStateException("db down")).when(inventoryPricing).setDeliveryCharges(any());

    assertThrows(IllegalStateException.class, () -> recorder.record(invoice));
  }

  @Test
  void aFailedCalculationWritesNothingAndIsNotThrown() {
    line("1000", "9");
    invoice.setShippingCharge(new BigDecimal("200"));
    when(purchaseTaxRecorder.isInterstate(any())).thenThrow(new IllegalStateException("no shop"));

    assertDoesNotThrow(() -> recorder.record(invoice));

    verify(inventoryPricing, never()).setDeliveryCharges(any());
  }
}
