package com.inventory.taxation.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.RefundRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.taxation.domain.gstr1.Gstr1ReportContext;
import com.inventory.taxation.domain.model.GstHsnIssue;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.domain.repository.CustomerRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/** GSTR-1 lists every line it would file under an HSN the portal rejects, so it can be fixed first. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Gstr1DataAggregatorHsnIssueTest {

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
    Set<String> gstList = Set.of("3004", "30049099", "33049990");
    when(hsnSacCatalog.isKnown(any())).thenAnswer(call -> gstList.contains(call.<String>getArgument(0)));
  }

  private static PurchaseItem item(String hsn, String halfGst, String amount) {
    PurchaseItem item = new PurchaseItem();
    item.setHsn(hsn);
    item.setName("item " + hsn);
    item.setQuantity(BigDecimal.ONE);
    item.setCgst(halfGst);
    item.setSgst(halfGst);
    item.setTotalAmount(new BigDecimal(amount));
    return item;
  }

  private void sale(String id, String customerGstin, boolean interstate, PurchaseItem... items) {
    Customer customer = new Customer();
    customer.setId("c-" + id);
    customer.setName("Buyer " + id);
    customer.setGstin(customerGstin);
    customers.add(customer);
    Purchase purchase = new Purchase();
    purchase.setId(id);
    purchase.setInvoiceNo(id);
    purchase.setCustomerId(customer.getId());
    purchase.setInterstate(interstate);
    purchase.setSoldAt(Instant.parse("2026-08-14T06:00:00Z"));
    purchase.setItems(List.of(items));
    BigDecimal grand = BigDecimal.ZERO;
    for (PurchaseItem i : items) grand = grand.add(i.getTotalAmount());
    purchase.setGrandTotal(grand);
    purchases.add(purchase);
  }

  private static void assertMoney(String expected, BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual),
        "expected " + expected + " but was " + actual);
  }

  @Test
  void validCodesRaiseNoIssue() {
    sale("T1", "10ATAPK0829J1Z5", false, item("3004", "2.5", "105.00"), item("33049990", "9", "118.00"));

    assertTrue(aggregator.buildContext("s1", "2026-08").getHsnIssues().isEmpty());
  }

  @Test
  void aLineWithNoHsnAnywhereIsListedWithoutACode() {
    sale("T2", "10ATAPK0829J1Z5", false, item(null, "2.5", "105.00"));

    List<GstHsnIssue> issues = aggregator.buildContext("s1", "2026-08").getHsnIssues();

    assertEquals(1, issues.size());
    assertEquals("T2", issues.get(0).getDocumentNo());
    assertEquals("item null", issues.get(0).getItemName());
    assertNull(issues.get(0).getHsn());
  }

  @Test
  void aMalformedCodeIsListedOncePerInvoiceAndItemB2bAndB2cAlike() {
    sale("T3", "10ATAPK0829J1Z5", false, item("13004", "2.5", "105.00"), item("13004", "2.5", "52.50"));
    sale("T4", null, false, item("13004", "2.5", "105.00"));

    List<GstHsnIssue> issues = aggregator.buildContext("s1", "2026-08").getHsnIssues();

    assertEquals(List.of("T3", "T4"), issues.stream().map(GstHsnIssue::getDocumentNo).toList());
    assertEquals("13004", issues.get(0).getHsn());
  }

  @Test
  void aWellFormedCodeThatIsNotInTheGstListIsListed() {
    sale("T5", "10ATAPK0829J1Z5", false, item("30049009", "2.5", "105.00"), item("30049099", "2.5", "52.50"));

    List<GstHsnIssue> issues = aggregator.buildContext("s1", "2026-08").getHsnIssues();

    assertEquals(1, issues.size());
    assertEquals("T5", issues.get(0).getDocumentNo());
    assertEquals("30049009", issues.get(0).getHsn());
  }
}
