package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.gst.SupplyPlacement;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.mapper.PurchaseMapperImpl;
import com.inventory.product.rest.dto.request.AddToCartRequest;
import com.inventory.product.rest.dto.request.CreateEstimateRequest;
import com.inventory.product.rest.dto.request.CreateQuotationRequest;
import com.inventory.product.rest.dto.response.AddToCartResponse;
import com.inventory.product.service.vertical.CartContributorResolver;
import com.inventory.product.service.vertical.QuotationCreateOrchestrator;
import com.inventory.product.validation.CheckoutValidator;
import com.inventory.user.api.PurchaseCustomer;
import com.inventory.user.service.CustomerService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

/** Saving a cart, quotation or estimate tells the cashier when a typed email or phone was not kept. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CheckoutServiceCustomerContactTest {

  private static final String SHOP = "shop-1";
  private static final String USER = "user-1";

  @Mock private PurchaseRepository purchaseRepository;
  @Mock private InventoryRepository inventoryRepository;
  @Mock private CheckoutValidator checkoutValidator;
  @Mock private PackagingUnitService packagingUnitService;
  @Mock private ShopRepository shopRepository;
  @Mock private QuotationService quotationService;
  @Mock private ObjectProvider<SupplyPlacement> supplyPlacement;
  @Mock private HttpServletRequest httpRequest;
  @Mock private CustomerService customerService;
  @Mock private CartContributorResolver cartContributorResolver;
  @Mock private PurchaseTargetedWriter purchaseTargetedWriter;
  @Mock private QuotationCreateOrchestrator quotationCreateOrchestrator;
  @Mock private InvoiceSequenceService invoiceSequenceService;
  @Mock private MetricsWrapper metrics;
  @Spy private PurchaseMapperImpl purchaseMapper;
  @Spy private CartRateResolver cartRateResolver;
  @InjectMocks private CheckoutService checkoutService;
  @InjectMocks private QuotationService realQuotationService;
  @InjectMocks private EstimateService estimateService;

  @BeforeEach
  void setUp() {
    when(httpRequest.getAttribute("shopId")).thenReturn(SHOP);
    when(httpRequest.getAttribute("userId")).thenReturn(USER);
    when(quotationService.quotedBaseQuantitiesByLot(any(), any())).thenReturn(Map.of());
    when(cartContributorResolver.resolveContributor(any())).thenReturn(Optional.empty());
    when(quotationCreateOrchestrator.allocateTokenForNewQuotation(any(), any())).thenReturn(Optional.empty());
    when(checkoutValidator.resolveAndValidateCartBillingMode(any(), any())).thenReturn(BillingMode.REGULAR);
    when(shopRepository.findById(any())).thenReturn(Optional.empty());
    when(purchaseRepository.save(any(Purchase.class))).thenAnswer(i -> i.getArgument(0));
    when(purchaseTargetedWriter.snapshot(any(Purchase.class))).thenReturn(new Document());
    when(purchaseTargetedWriter.writeCart(any(), any(Purchase.class), any()))
        .thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);
    doReturn(new AddToCartResponse()).when(purchaseMapper).toAddToCartResponse(any());
    when(customerService.resolvePurchaseCustomer(any(), any(), any()))
        .thenReturn(new PurchaseCustomer("c1", true, false));
  }

  @Test
  void theCartSaysTheEmailWasNotSaved() {
    Purchase cart = existingCart();
    AddToCartRequest request = cartRequest();
    request.setCustomerPhone("9800000001");
    request.setCustomerEmail("new@x.in");

    AddToCartResponse response = checkoutService.addToCart(request, httpRequest);

    assertEquals("c1", cart.getCustomerId());
    assertTrue(response.getEmailNotSaved());
    assertNull(response.getPhoneNotSaved());
  }

  @Test
  void anItemOnlySaveSaysNothing() {
    existingCart();

    AddToCartResponse response = checkoutService.addToCart(cartRequest(), httpRequest);

    assertNull(response.getEmailNotSaved());
    assertNull(response.getPhoneNotSaved());
    verify(customerService, never()).resolvePurchaseCustomer(any(), any(), any());
  }

  @Test
  void aNewQuotationSaysTheEmailWasNotSaved() {
    CreateQuotationRequest request = new CreateQuotationRequest();
    request.setBusinessType("pharmacy");

    assertTrue(realQuotationService.createQuotation(request, USER, SHOP).getEmailNotSaved());
  }

  @Test
  void aNewEstimateSaysTheEmailWasNotSaved() {
    CreateEstimateRequest request = new CreateEstimateRequest();
    request.setBusinessType("pharmacy");

    assertTrue(estimateService.createEstimate(request, USER, SHOP).getEmailNotSaved());
  }

  private Purchase existingCart() {
    Purchase cart = new Purchase();
    cart.setId("p1");
    cart.setShopId(SHOP);
    cart.setCustomerId("before");
    when(quotationService.resolveTargetCart(any(), anyString(), anyString())).thenReturn(cart);
    return cart;
  }

  private static AddToCartRequest cartRequest() {
    AddToCartRequest request = new AddToCartRequest();
    request.setBusinessType("pharmacy");
    request.setPurchaseId("p1");
    request.setItems(List.of());
    return request;
  }
}
