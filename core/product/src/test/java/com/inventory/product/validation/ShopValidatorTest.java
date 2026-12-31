package com.inventory.product.validation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.rest.dto.request.RegisterShopRequest;
import com.inventory.product.rest.dto.response.LocationDto;
import org.junit.jupiter.api.Test;

class ShopValidatorTest {

  private final ShopValidator validator = new ShopValidator();

  /** No shop type, GSTIN or PAN. */
  private static RegisterShopRequest request(String verticalId) {
    RegisterShopRequest request = new RegisterShopRequest();
    request.setName("Test Shop");
    request.setBusinessId("b1");
    LocationDto location = new LocationDto();
    location.setPrimaryAddress("1 Road");
    location.setState("Rajasthan");
    location.setCity("Jaipur");
    location.setPin("302001");
    request.setLocation(location);
    request.setContactEmail("owner@example.com");
    request.setContactPhone("9876543210");
    request.setVerticalId(verticalId);
    return request;
  }

  @Test
  void anHrShopNeedsNoShopType() {
    for (String id : new String[] {"hr", " HR "}) {
      assertDoesNotThrow(() -> validator.validateRegisterRequest(request(id)), id);
    }
  }

  @Test
  void otherShopsStillNeedAShopType() {
    for (String id : new String[] {"medical", "hrx", "", null}) {
      ValidationException e =
          assertThrows(
              ValidationException.class,
              () -> validator.validateRegisterRequest(request(id)),
              String.valueOf(id));
      assertEquals("Business type (shop type) is required", e.getMessage());
    }
  }
}
