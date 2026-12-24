package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.plan.service.UsageService;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.UpdatePurchaseStatusRequest;
import com.inventory.product.rest.dto.response.CheckoutResponse;
import com.inventory.product.service.estimate.EstimateInventoryPolicy;
import com.inventory.product.service.vertical.CafeRecipeDeduction;
import com.inventory.product.service.vertical.CheckoutCompletionOrchestrator;
import com.inventory.product.validation.CheckoutValidator;
import com.mongodb.client.result.UpdateResult;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Completing a cafe bill asks for its recipe stock after the bill is saved, and nothing that
 * happens there can fail the sale.
 */
class CheckoutServiceRecipeDeductionTest {

  private static final String SHOP_ID = "shop-1";
  private static final String USER_ID = "user-1";
  private static final String BILL_ID = "bill-7";

  private InMemoryPurchases purchases;
  private CheckoutService checkoutService;
  private CafeRecipeDeduction recipeDeduction;
  private InventoryRepository inventoryRepository;

  @BeforeEach
  void setUp() {
    purchases = new InMemoryPurchases();
    checkoutService = new CheckoutService();
    CheckoutCompletionOrchestrator orchestrator = mock(CheckoutCompletionOrchestrator.class);
    when(orchestrator.onPurchaseCompleted(any(Purchase.class))).thenReturn(Optional.empty());
    PurchaseMapper purchaseMapper = mock(PurchaseMapper.class);
    when(purchaseMapper.toCheckoutResponse(any(Purchase.class))).thenReturn(new CheckoutResponse());
    InvoiceSequenceService invoiceSequenceService = mock(InvoiceSequenceService.class);
    when(invoiceSequenceService.getNextInvoiceNo(anyString())).thenReturn("INV-0001");
    inventoryRepository = mock(InventoryRepository.class);
    MongoTemplate inventoryTemplate = mock(MongoTemplate.class);
    lenient()
        .when(inventoryTemplate.updateFirst(any(Query.class), any(UpdateDefinition.class), eq(Inventory.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
    recipeDeduction = mock(CafeRecipeDeduction.class);

    ReflectionTestUtils.setField(checkoutService, "purchaseRepository", purchases.repository());
    ReflectionTestUtils.setField(checkoutService, "purchaseMapper", purchaseMapper);
    ReflectionTestUtils.setField(checkoutService, "checkoutValidator", new CheckoutValidator());
    ReflectionTestUtils.setField(checkoutService, "usageService", mock(UsageService.class));
    ReflectionTestUtils.setField(checkoutService, "invoiceSequenceService", invoiceSequenceService);
    ReflectionTestUtils.setField(checkoutService, "checkoutCompletionOrchestrator", orchestrator);
    ReflectionTestUtils.setField(checkoutService, "estimateInventoryPolicy", mock(EstimateInventoryPolicy.class));
    ReflectionTestUtils.setField(
        checkoutService, "purchaseTargetedWriter", new PurchaseTargetedWriter(purchases.mongoTemplate()));
    ReflectionTestUtils.setField(checkoutService, "inventoryRepository", inventoryRepository);
    ReflectionTestUtils.setField(checkoutService, "mongoTemplate", inventoryTemplate);
    ReflectionTestUtils.setField(checkoutService, "cafeRecipeDeduction", recipeDeduction);
  }

  @Test
  void aCompletedMenuBillAsksForTheCatchUp() {
    purchases.seed(bill(menuLine()));

    settle();

    verify(recipeDeduction).catchUp(SHOP_ID);
  }

  @Test
  void aBillWithOnlyStockLinesDoesNot() {
    Inventory lot = new Inventory();
    lot.setId("lot-cola");
    lot.setShopId(SHOP_ID);
    lot.setThresholdCount(0);
    lot.setCurrentBaseCount(10);
    lot.setSoldBaseCount(0);
    lot.setCurrentCount(BigDecimal.TEN);
    lot.setSoldCount(BigDecimal.ZERO);
    when(inventoryRepository.findAllById(any())).thenReturn(List.of(lot));
    PurchaseItem cola = new PurchaseItem();
    cola.setSellableRef("inventory:lot-cola");
    cola.setStockRef("inventory:lot-cola");
    cola.setSellMode("direct");
    cola.setName("Cola");
    cola.setBaseQuantity(1);
    cola.setQuantity(BigDecimal.ONE);
    cola.setPriceToRetail(new BigDecimal("40"));
    cola.setTotalAmount(new BigDecimal("40"));
    purchases.seed(bill(cola));

    settle();

    assertEquals(PurchaseStatus.COMPLETED, purchases.read(BILL_ID).getStatus());
    verify(recipeDeduction, never()).catchUp(anyString());
  }

  @Test
  void aThrowingCatchUpStillCompletesTheSale() {
    doThrow(new IllegalStateException("executor gone")).when(recipeDeduction).catchUp(SHOP_ID);
    purchases.seed(bill(menuLine()));

    settle();

    assertEquals(PurchaseStatus.COMPLETED, purchases.read(BILL_ID).getStatus());
  }

  @Test
  void anAppWithoutRecipesStillCompletes() {
    ReflectionTestUtils.setField(checkoutService, "cafeRecipeDeduction", null);
    purchases.seed(bill(menuLine()));

    settle();

    assertEquals(PurchaseStatus.COMPLETED, purchases.read(BILL_ID).getStatus());
  }

  private void settle() {
    UpdatePurchaseStatusRequest request = new UpdatePurchaseStatusRequest();
    request.setPurchaseId(BILL_ID);
    request.setStatus(PurchaseStatus.COMPLETED);
    request.setPaymentMethod("CASH");
    HttpServletRequest http = mock(HttpServletRequest.class);
    when(http.getAttribute("shopId")).thenReturn(SHOP_ID);
    when(http.getAttribute("userId")).thenReturn(USER_ID);
    checkoutService.updatePurchaseStatus(request, http);
  }

  private static PurchaseItem menuLine() {
    PurchaseItem tea = new PurchaseItem();
    tea.setLineRef("a1");
    tea.setSellableRef("menu:tea");
    tea.setSellMode("menu");
    tea.setName("Tea");
    tea.setBaseQuantity(2);
    tea.setQuantity(BigDecimal.valueOf(2));
    tea.setSaleUnit("UNIT");
    tea.setPriceToRetail(new BigDecimal("60"));
    tea.setTotalAmount(new BigDecimal("60"));
    return tea;
  }

  private static Purchase bill(PurchaseItem line) {
    Purchase bill = new Purchase();
    bill.setId(BILL_ID);
    bill.setShopId(SHOP_ID);
    bill.setUserId(USER_ID);
    bill.setStatus(PurchaseStatus.PENDING);
    bill.setBillingMode(BillingMode.REGULAR);
    bill.setGrandTotal(line.getTotalAmount());
    bill.setCreatedAt(Instant.now());
    bill.setUpdatedAt(Instant.now());
    bill.setItems(new ArrayList<>(List.of(line)));
    return bill;
  }
}
