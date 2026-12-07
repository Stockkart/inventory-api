package com.inventory.product.service.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

import com.inventory.plan.api.port.ShopPort.AdminShop;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.service.ShopService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShopProviderImplAdminShopsTest {

  private static final Instant CREATED = Instant.parse("2026-01-01T00:00:00Z");

  @Mock private ShopRepository shopRepository;

  private ShopProviderImpl provider;

  private final Shop approved = shop("S1", "Kuber Pharma", "APPROVED", true, "9876543210");
  private final Shop pending = shop("S2", "Pending Store", "PENDING", true, "9000000002");
  private final Shop rejected = shop("S3", "Rejected Store", "REJECTED", true, "9000000003");
  private final Shop inactive = shop("S4", "Dormant Mart", "APPROVED", false, "9000000004");

  @BeforeEach
  void setUp() {
    ShopService shopService = new ShopService();
    ReflectionTestUtils.setField(shopService, "shopRepository", shopRepository);
    provider = new ShopProviderImpl();
    ReflectionTestUtils.setField(provider, "shopService", shopService);
    when(shopRepository.findAdminFieldsApprovedActive()).thenReturn(List.of(approved));
    when(shopRepository.findAdminFields()).thenReturn(List.of(approved, pending, rejected, inactive));
  }

  @Test
  void defaultScopeIsApprovedAndActive() {
    List<AdminShop> shops = provider.adminShops(null, false);

    assertEquals(List.of("S1"), shops.stream().map(AdminShop::shopId).toList());
    AdminShop s = shops.get(0);
    assertEquals("Kuber Pharma", s.name());
    assertEquals("APPROVED", s.state());
    assertEquals("9876543210", s.contactPhone());
    assertEquals("plan-1", s.planId());
    assertEquals(CREATED, s.createdAt());
    assertEquals(CREATED.plusSeconds(86400), s.planExpiryDate());
    assertEquals("s1@x.in", s.contactEmail());
    assertEquals(true, s.active());
  }

  @Test
  void includeInactiveKeepsEveryShop() {
    List<AdminShop> shops = provider.adminShops(null, true);

    assertEquals(List.of("S1", "S2", "S3", "S4"), shops.stream().map(AdminShop::shopId).toList());
    assertEquals(false, shops.get(3).active());
    assertEquals("PENDING", shops.get(1).state());
  }

  @Test
  void queryMatchesNamePhoneOrId() {
    assertEquals(List.of("S4"), ids(provider.adminShops("dormant", true)));
    assertEquals(List.of("S3"), ids(provider.adminShops("0003", true)));
    assertEquals(List.of("S2"), ids(provider.adminShops("s2", true)));
    assertEquals(List.of(), ids(provider.adminShops("zzz", true)));
    assertEquals(List.of("S1"), ids(provider.adminShops("  KUBER ", false)));
    // regex metacharacters are plain text
    assertEquals(List.of(), ids(provider.adminShops(".*", true)));
  }

  private static List<String> ids(List<AdminShop> shops) {
    return shops.stream().map(AdminShop::shopId).toList();
  }

  private static Shop shop(String id, String name, String status, boolean active, String phone) {
    Shop s = new Shop();
    s.setShopId(id);
    s.setName(name);
    s.setStatus(status);
    s.setActive(active);
    s.setContactPhone(phone);
    s.setContactEmail(id.toLowerCase() + "@x.in");
    s.setPlanId("plan-1");
    s.setPlanExpiryDate(CREATED.plusSeconds(86400));
    s.setCreatedAt(CREATED);
    return s;
  }
}
