package com.inventory.product.validation;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.rest.dto.request.CreateInventoryRequest;
import com.inventory.product.rest.dto.request.UpdateInventoryRequest;
import com.inventory.product.service.PackagingUnitService;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Every GST sale line is filed under its item's HSN, so a taxable lot must carry a valid code
 * (4, 6 or 8 digits, and in the GST HSN list); a BASIC lot may carry none.
 */
class InventoryValidatorHsnTest {

  /** A stand-in for the GST HSN list: {@code 30049009} has the shape but is not a tariff line. */
  private static final Set<String> GST_LIST = Set.of("3004", "330499", "33049990", "30049099");

  private final InventoryValidator validator =
      new InventoryValidator(mock(PackagingUnitService.class), GST_LIST::contains);

  private static CreateInventoryRequest create(BillingMode mode, String hsn) {
    CreateInventoryRequest r = new CreateInventoryRequest();
    r.setName("Aloe vera gel");
    r.setCount(10);
    r.setBillingMode(mode);
    if (mode != BillingMode.BASIC) {
      r.setSgst("2.5");
      r.setCgst("2.5");
    }
    r.setHsn(hsn);
    return r;
  }

  @Test
  void taxableLotWithoutHsnIsRejected() {
    assertThatThrownBy(() -> validator.validateCreateRequest(create(BillingMode.REGULAR, null)))
        .isInstanceOf(ValidationException.class).hasMessage(InventoryValidator.HSN_REQUIRED);
    assertThatThrownBy(() -> validator.validateCreateRequest(create(null, "  ")))
        .isInstanceOf(ValidationException.class).hasMessage(InventoryValidator.HSN_REQUIRED);
  }

  @Test
  void malformedHsnIsRejected() {
    for (String bad : new String[] {"13004", "0", "0000", "3004.90", "30A4", "300490991"}) {
      assertThatThrownBy(() -> validator.validateCreateRequest(create(BillingMode.REGULAR, bad)))
          .as(bad).isInstanceOf(ValidationException.class).hasMessage(InventoryValidator.HSN_INVALID);
    }
  }

  @Test
  void fourSixOrEightDigitsAreAccepted() {
    for (String ok : new String[] {"3004", "330499", "33049990"}) {
      assertThatCode(() -> validator.validateCreateRequest(create(BillingMode.REGULAR, ok)))
          .as(ok).doesNotThrowAnyException();
    }
  }

  @Test
  void basicLotMayHaveNoHsnButNotABadOne() {
    assertThatCode(() -> validator.validateCreateRequest(create(BillingMode.BASIC, null)))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> validator.validateCreateRequest(create(BillingMode.BASIC, "13004")))
        .isInstanceOf(ValidationException.class).hasMessage(InventoryValidator.HSN_INVALID);
  }

  @Test
  void anUpdateThatLeavesHsnAloneIsAcceptedEvenOnAnOldLotWithout() {
    UpdateInventoryRequest r = new UpdateInventoryRequest();
    r.setName("Renamed");
    assertThatCode(() -> {
      validator.validateUpdateRequest(r);
      validator.validateHsnKept(r, BillingMode.REGULAR);
    }).doesNotThrowAnyException();
  }

  @Test
  void anUpdateMayNotSendAMalformedHsn() {
    UpdateInventoryRequest r = new UpdateInventoryRequest();
    r.setHsn("13004");
    assertThatThrownBy(() -> validator.validateUpdateRequest(r))
        .isInstanceOf(ValidationException.class).hasMessage(InventoryValidator.HSN_INVALID);
  }

  @Test
  void anUpdateMayNotBlankOrClearATaxableLotsHsn() {
    UpdateInventoryRequest blank = new UpdateInventoryRequest();
    blank.setHsn("");
    assertThatThrownBy(() -> validator.validateHsnKept(blank, BillingMode.REGULAR))
        .isInstanceOf(ValidationException.class).hasMessage(InventoryValidator.HSN_REQUIRED);

    UpdateInventoryRequest clear = new UpdateInventoryRequest();
    clear.setClearFields(Set.of("hsn"));
    assertThatThrownBy(() -> validator.validateHsnKept(clear, null))
        .isInstanceOf(ValidationException.class).hasMessage(InventoryValidator.HSN_REQUIRED);
  }

  @Test
  void aBasicLotMayClearItsHsn() {
    UpdateInventoryRequest clear = new UpdateInventoryRequest();
    clear.setClearFields(Set.of("hsn"));
    assertThatCode(() -> validator.validateHsnKept(clear, BillingMode.BASIC)).doesNotThrowAnyException();

    UpdateInventoryRequest toBasic = new UpdateInventoryRequest();
    toBasic.setBillingMode(BillingMode.BASIC);
    toBasic.setClearFields(Set.of("hsn"));
    assertThatCode(() -> validator.validateHsnKept(toBasic, BillingMode.REGULAR)).doesNotThrowAnyException();
  }

  @Test
  void aWellFormedCodeNotInTheGstListIsRejectedOnCreate() {
    assertThatThrownBy(() -> validator.validateCreateRequest(create(BillingMode.REGULAR, "30049009")))
        .isInstanceOf(ValidationException.class)
        .hasMessage("HSN code 30049009 is not in the GST HSN list");
    assertThatThrownBy(() -> validator.validateCreateRequest(create(BillingMode.BASIC, "30049009")))
        .isInstanceOf(ValidationException.class)
        .hasMessage("HSN code 30049009 is not in the GST HSN list");
    assertThatCode(() -> validator.validateCreateRequest(create(BillingMode.REGULAR, "30049099")))
        .doesNotThrowAnyException();
  }

  @Test
  void anUpdateMayNotSendAWellFormedCodeNotInTheGstList() {
    UpdateInventoryRequest unknown = new UpdateInventoryRequest();
    unknown.setHsn("30049009");
    assertThatThrownBy(() -> validator.validateUpdateRequest(unknown))
        .isInstanceOf(ValidationException.class)
        .hasMessage("HSN code 30049009 is not in the GST HSN list");

    UpdateInventoryRequest known = new UpdateInventoryRequest();
    known.setHsn("30049099");
    assertThatCode(() -> validator.validateUpdateRequest(known)).doesNotThrowAnyException();
  }

  @Test
  void aMalformedCodeKeepsTheShapeMessageNotTheListOne() {
    assertThatThrownBy(() -> validator.validateCreateRequest(create(BillingMode.REGULAR, "3004.90.09")))
        .isInstanceOf(ValidationException.class).hasMessage(InventoryValidator.HSN_INVALID);
  }
}
