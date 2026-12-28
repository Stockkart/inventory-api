package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.validation.CheckoutValidator;
import com.inventory.user.service.CustomerService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Searching bills by product hands the text to the one sales query (the lines are in the bill's
 * own document, so there is no second query), and refuses text that cannot be searched for with a
 * 400 instead of the 500 the query would give.
 */
class CheckoutServiceProductSearchTest {

  private static final String SHOP = "shop-1";

  private PurchaseRepository purchaseRepository;
  private CustomerService customerService;
  private CheckoutService service;
  private MockHttpServletRequest request;

  @BeforeEach
  void setUp() {
    purchaseRepository = mock(PurchaseRepository.class);
    customerService = mock(CustomerService.class);
    PurchaseMapper purchaseMapper = mock(PurchaseMapper.class);
    when(purchaseMapper.toPurchaseSummaryDtos(any())).thenReturn(List.of());
    when(purchaseRepository.search(any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(new PageImpl<Purchase>(List.of()));

    service = new CheckoutService();
    ReflectionTestUtils.setField(service, "customerService", customerService);
    ReflectionTestUtils.setField(service, "purchaseRepository", purchaseRepository);
    ReflectionTestUtils.setField(service, "purchaseMapper", purchaseMapper);
    ReflectionTestUtils.setField(service, "checkoutValidator", mock(CheckoutValidator.class));

    request = new MockHttpServletRequest();
    request.setAttribute("shopId", SHOP);
    request.setAttribute("userId", "user-1");
  }

  @Test
  void theProductTextIsTrimmedAndGoesToTheSalesQuery() {
    service.searchPurchases(1, 20, null, null, null, null, null, "  crocin ", request);

    verify(purchaseRepository).search(eq(SHOP), any(), any(), any(), isNull(), eq("crocin"), any());
    // a product search asks nothing of the customers
    verifyNoInteractions(customerService);
  }

  @Test
  void noProductTextMeansNoRestriction() {
    service.searchPurchases(1, 20, null, null, null, null, null, null, request);
    service.searchPurchases(1, 20, null, null, null, null, null, "   ", request);

    verify(purchaseRepository, org.mockito.Mockito.times(2))
        .search(eq(SHOP), any(), any(), any(), isNull(), isNull(), any());
  }

  @Test
  void textThatIsNotAValidSearchIsRefusedBeforeAnyQuery() {
    assertThatThrownBy(() -> service.searchPurchases(1, 20, null, null, null, null, null, "crocin (", request))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Product search is not valid; try part of the product name");

    verifyNoInteractions(purchaseRepository);
  }

  @Test
  void textOverAHundredCharactersIsRefused() {
    String justRight = "a".repeat(CheckoutService.MAX_PRODUCT_SEARCH_LENGTH);

    assertThat(CheckoutService.productSearchPattern(justRight)).isEqualTo(justRight);
    assertThatThrownBy(() -> service.searchPurchases(1, 20, null, null, null, null, null, justRight + "a", request))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Product search must be at most 100 characters");
    verifyNoInteractions(purchaseRepository);
  }
}
