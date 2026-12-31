package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.plan.api.Referrals;
import com.inventory.pluginengine.schema.VerticalSchema;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.VerticalSchemaDocument;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.domain.repository.VerticalSchemaRepository;
import com.inventory.product.mapper.ShopMapper;
import com.inventory.product.rest.dto.request.RegisterShopRequest;
import com.inventory.product.rest.dto.response.LocationDto;
import com.inventory.product.service.vertical.VerticalCatalogService;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.service.UserShopMembershipService;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** An "HR only" signup against the shipped seed: no shop type and no licence fields. */
@ExtendWith(MockitoExtension.class)
class ShopServiceHrRegistrationTest {

  @Mock private ShopRepository shopRepository;
  @Spy private ShopMapper shopMapper = Mappers.getMapper(ShopMapper.class);
  @Spy private ShopValidator shopValidator;
  @Mock private UserAccountRepository userAccountRepository;
  @Mock private UserShopMembershipService membershipService;
  @Mock private VerticalSchemaRepository schemaRepository;
  @Mock private MetricsWrapper metrics;
  @Mock private Referrals referralAttributionService;

  @InjectMocks private ShopService shopService;

  @Test
  void anHrShopWithNoShopTypeOrLicenceIsSavedWithTheSeedsVersion() throws Exception {
    VerticalSchema seed;
    try (InputStream in = getClass().getResourceAsStream("/seeds/hr-v1.json")) {
      seed = new ObjectMapper().readValue(in, VerticalSchema.class);
    }
    VerticalSchemaDocument row = new VerticalSchemaDocument();
    row.setVerticalId(seed.getVerticalId());
    row.setVersion(seed.getVersion());
    when(schemaRepository.findByVerticalIdAndStatus("hr", "ACTIVE")).thenReturn(List.of(row));
    ReflectionTestUtils.setField(
        shopService, "verticalCatalogService", new VerticalCatalogService(schemaRepository));
    when(userAccountRepository.findById("user-1")).thenReturn(Optional.of(new UserAccount()));
    when(shopRepository.save(any(Shop.class))).thenAnswer(inv -> inv.getArgument(0));

    LocationDto location = new LocationDto();
    location.setPrimaryAddress("1 Main Road");
    location.setState("Karnataka");
    location.setCity("Bengaluru");
    location.setPin("560001");
    RegisterShopRequest request = new RegisterShopRequest();
    request.setName("New Office");
    request.setBusinessId("business-1");
    request.setLocation(location);
    request.setContactEmail("new@shop.in");
    request.setContactPhone("9876543210");
    request.setVerticalId("hr");

    shopService.register(request, "user-1");

    ArgumentCaptor<Shop> saved = ArgumentCaptor.forClass(Shop.class);
    verify(shopRepository).save(saved.capture());
    assertEquals("hr", saved.getValue().getVerticalId());
    assertEquals(seed.getVersion(), saved.getValue().getPluginVersion());
    assertNull(saved.getValue().getShopType());
    assertNull(saved.getValue().getDlNo());
    assertNull(saved.getValue().getFssai());
  }
}
