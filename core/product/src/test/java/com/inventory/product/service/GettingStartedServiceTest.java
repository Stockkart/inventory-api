package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopInvoiceSettingsRepository;
import com.inventory.product.rest.dto.response.GettingStartedResponse;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.api.ShopTeam;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/** guided-tour R5.2: four existence checks for the shop's owner, and nobody else. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GettingStartedServiceTest {

  private static final String SHOP = "shop-1";
  private static final String OWNER = "owner-1";

  @Mock private ShopPermissions shopPermissions;
  @Mock private ShopTeam shopTeam;
  @Mock private ProductRepository productRepository;
  @Mock private PurchaseRepository purchaseRepository;
  @Mock private ShopInvoiceSettingsRepository invoiceSettingsRepository;
  @InjectMocks private GettingStartedService service;

  private void given(boolean product, boolean sale, boolean invoice, boolean staff) {
    when(shopPermissions.hasOwnerAccess(SHOP, OWNER)).thenReturn(true);
    when(productRepository.existsByShopId(SHOP)).thenReturn(product);
    when(purchaseRepository.existsByShopIdAndStatus(SHOP, PurchaseStatus.COMPLETED)).thenReturn(sale);
    when(invoiceSettingsRepository.existsByShopId(SHOP)).thenReturn(invoice);
    when(shopTeam.hasStaff(SHOP, OWNER)).thenReturn(staff);
  }

  @Test
  void aNewShopHasNothingDone() {
    given(false, false, false, false);

    assertThat(service.status(SHOP, OWNER)).isEqualTo(new GettingStartedResponse(false, false, false, false));
  }

  @ParameterizedTest
  @CsvSource({
      "true,false,false,false",
      "false,true,false,false",
      "false,false,true,false",
      "false,false,false,true",
      "true,true,true,true"})
  void eachRowIsItsOwnAnswer(boolean product, boolean sale, boolean invoice, boolean staff) {
    given(product, sale, invoice, staff);

    assertThat(service.status(SHOP, OWNER)).isEqualTo(new GettingStartedResponse(product, sale, invoice, staff));
  }

  @Test
  void onlyCompletedSalesCount() {
    given(false, false, false, false);

    service.status(SHOP, OWNER);

    // an open cart or a draft estimate is not a sale
    verify(purchaseRepository).existsByShopIdAndStatus(SHOP, PurchaseStatus.COMPLETED);
  }

  @Test
  void someoneWhoDoesNotOwnTheShopIsRefusedBeforeAnythingIsRead() {
    when(shopPermissions.hasOwnerAccess(SHOP, "cashier-1")).thenReturn(false);

    assertThatThrownBy(() -> service.status(SHOP, "cashier-1"))
        .isInstanceOfSatisfying(BaseException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
    verifyNoInteractions(productRepository, purchaseRepository, invoiceSettingsRepository, shopTeam);
  }

  @Test
  void theOwnerOfAnotherShopIsRefused() {
    when(shopPermissions.hasOwnerAccess("shop-2", OWNER)).thenReturn(false);

    assertThatThrownBy(() -> service.status("shop-2", OWNER)).isInstanceOf(BaseException.class);
    verifyNoInteractions(productRepository, purchaseRepository, invoiceSettingsRepository, shopTeam);
  }

  @ParameterizedTest
  @CsvSource(value = {"NULL,owner-1", "'',owner-1", "shop-1,NULL", "shop-1,' '"}, nullValues = "NULL")
  void aCallWithoutAShopOrAUserIsNotAuthenticated(String shopId, String userId) {
    assertThatThrownBy(() -> service.status(shopId, userId)).isInstanceOf(AuthenticationException.class);

    verifyNoInteractions(shopPermissions, productRepository, purchaseRepository, invoiceSettingsRepository,
        shopTeam);
  }
}
