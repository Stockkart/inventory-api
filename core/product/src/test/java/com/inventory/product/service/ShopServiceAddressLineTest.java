package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.Location;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.service.ShopService.ShopReceiptInfo;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** {@code ShopSummary.addressLine} (HR payslips, R10.2). */
class ShopServiceAddressLineTest {

  @Test
  void joinsTheStoredPartsInInvoiceOrder() {
    Location location = new Location("12 MG Road", " ", "Karnataka", "Bengaluru", "560001", "IN");

    assertEquals("12 MG Road, Bengaluru, Karnataka, 560001", ShopService.addressLine(location));
  }

  @Test
  void noAddressIsNull() {
    assertNull(ShopService.addressLine(null));
    assertNull(ShopService.addressLine(new Location()));
  }

  @Test
  void receiptShopCarriesNameGstinAndPhone() {
    Shop shop = new Shop();
    shop.setName("Kuber Pharma");
    shop.setGstinNo("08ABCDE1234F1Z5");
    shop.setContactPhone("9828606899");

    ShopReceiptInfo info = receiptShopOf(Optional.of(shop)).orElseThrow();

    assertEquals("Kuber Pharma", info.name());
    assertEquals("08ABCDE1234F1Z5", info.gstin());
    assertEquals("9828606899", info.phone());
  }

  @Test
  void receiptShopWithoutGstinOrPhoneHasNulls() {
    Shop shop = new Shop();
    shop.setName("Kuber Pharma");

    ShopReceiptInfo info = receiptShopOf(Optional.of(shop)).orElseThrow();

    assertEquals("Kuber Pharma", info.name());
    assertNull(info.gstin());
    assertNull(info.phone());
  }

  @Test
  void unknownShopHasNoReceiptInfo() {
    assertTrue(receiptShopOf(Optional.empty()).isEmpty());
  }

  private static Optional<ShopReceiptInfo> receiptShopOf(Optional<Shop> stored) {
    ShopRepository repository = mock(ShopRepository.class);
    when(repository.findById("s1")).thenReturn(stored);
    ShopService service = new ShopService();
    ReflectionTestUtils.setField(service, "shopRepository", repository);
    return service.getReceiptShop("s1");
  }
}
