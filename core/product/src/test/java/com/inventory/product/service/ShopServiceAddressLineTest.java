package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.Location;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.user.service.ShopServiceAdapter.ShopSummary;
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
  void shopSummaryCarriesGstinAndPhone() {
    Shop shop = new Shop();
    shop.setName("Kuber Pharma");
    shop.setGstinNo("08ABCDE1234F1Z5");
    shop.setContactPhone("9828606899");

    ShopSummary summary = summaryOf(shop);

    assertEquals("Kuber Pharma", summary.getName());
    assertEquals("08ABCDE1234F1Z5", summary.getGstin());
    assertEquals("9828606899", summary.getPhone());
  }

  @Test
  void shopSummaryWithoutGstinOrPhoneHasNulls() {
    Shop shop = new Shop();
    shop.setName("Kuber Pharma");

    ShopSummary summary = summaryOf(shop);

    assertEquals("Kuber Pharma", summary.getName());
    assertNull(summary.getGstin());
    assertNull(summary.getPhone());
  }

  private static ShopSummary summaryOf(Shop shop) {
    ShopRepository repository = mock(ShopRepository.class);
    when(repository.findById("s1")).thenReturn(Optional.of(shop));
    ShopService service = new ShopService();
    ReflectionTestUtils.setField(service, "shopRepository", repository);
    return service.getShopSummary("s1");
  }
}
