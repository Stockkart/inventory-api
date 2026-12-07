package com.inventory.product.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.enums.ShopType;
import com.inventory.product.rest.dto.request.RegisterShopRequest;
import com.inventory.product.rest.dto.response.LocationDto;
import org.junit.jupiter.api.Test;

/** A shop's contact phone is a 10-digit Indian mobile, stored as the 10 digits. */
class ShopValidatorPhoneTest {

  private final ShopValidator validator = new ShopValidator();

  private static RegisterShopRequest request(String phone) {
    RegisterShopRequest r = new RegisterShopRequest();
    r.setName("Shop");
    r.setBusinessId("grocery");
    r.setLocation(new LocationDto("12 MG Road", null, "Karnataka", "Bengaluru", "560001", "IND"));
    r.setContactEmail("shop@example.test");
    r.setContactPhone(phone);
    r.setShopType(ShopType.RETAILER);
    return r;
  }

  @Test
  void tenDigitsOrWithCountryCodeAreNormalisedToTenDigits() {
    for (String typed : new String[] {"9876543210", "+91 98765 43210", "91-9876543210"}) {
      RegisterShopRequest r = request(typed);
      validator.validateRegisterRequest(r);
      assertEquals("9876543210", r.getContactPhone(), typed);
    }
  }

  @Test
  void anythingElseIsRefused() {
    for (String bad : new String[] {"98765", "98765432101", "+44 7700 900123", "abc"}) {
      assertThrows(ValidationException.class, () -> validator.validateRegisterRequest(request(bad)), bad);
    }
  }
}
