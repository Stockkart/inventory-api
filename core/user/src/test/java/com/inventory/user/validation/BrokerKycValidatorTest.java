package com.inventory.user.validation;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import com.inventory.user.rest.dto.request.BrokerKycRequest;
import org.junit.jupiter.api.Test;

public class BrokerKycValidatorTest {

  private final BrokerKycValidator validator = new BrokerKycValidator();

  public static BrokerKycRequest valid() {
    return new BrokerKycRequest("12 Main Rd", "B.Com", "1234 1234 1234", "Asha K", "HDFC Bank",
        "5012345566621", "hdfc0001234");
  }

  @Test
  void aValidRequestPasses() {
    assertThatCode(() -> validator.validate(valid())).doesNotThrowAnyException();
  }

  @Test
  void badAadhaarIfscAndAccountNameTheField() {
    BrokerKycRequest r = valid();
    r.setAadhaarNumber("12341234123");
    assertThatThrownBy(() -> validator.validate(r)).isInstanceOf(ValidationException.class).hasMessageContaining("Aadhaar");
    r.setAadhaarNumber("12341234123a");
    assertThatThrownBy(() -> validator.validate(r)).hasMessageContaining("Aadhaar");

    BrokerKycRequest i = valid();
    i.setIfsc("HDFC1001234");
    assertThatThrownBy(() -> validator.validate(i)).hasMessageContaining("IFSC");

    BrokerKycRequest a = valid();
    a.setBankAccountNumber("12345678");
    assertThatThrownBy(() -> validator.validate(a)).hasMessageContaining("account number");
  }

  @Test
  void blankTextFieldsAreRefused() {
    for (String field : new String[] {"address", "qualification", "holder", "bank"}) {
      BrokerKycRequest r = valid();
      switch (field) {
        case "address" -> r.setAddress(" ");
        case "qualification" -> r.setQualification(null);
        case "holder" -> r.setBankHolderName("");
        default -> r.setBankName(" ");
      }
      assertThatThrownBy(() -> validator.validate(r)).isInstanceOf(ValidationException.class);
    }
  }
}
