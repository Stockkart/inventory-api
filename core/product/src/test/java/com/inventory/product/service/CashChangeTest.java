package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.common.exception.ValidationException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CashChangeTest {

  @Test
  void noCustomerPaidMeansNothingToRecord() {
    assertNull(CashChange.of(new BigDecimal("1350"), null));
  }

  @Test
  void changeIsWhatWasHandedOverMinusTheCashDue() {
    CashChange.Result r = CashChange.of(new BigDecimal("1350.00"), new BigDecimal("1550"));
    assertEquals(0, new BigDecimal("1550.00").compareTo(r.cashReceived()));
    assertEquals(0, new BigDecimal("200.00").compareTo(r.changeReturned()));
  }

  @Test
  void exactCashIsAllowedAndGivesNoChange() {
    assertEquals(0, BigDecimal.ZERO.compareTo(CashChange.of(new BigDecimal("60"), new BigDecimal("60")).changeReturned()));
  }

  @Test
  void lessThanTheCashDueIsRefused() {
    assertThrows(ValidationException.class, () -> CashChange.of(new BigDecimal("60"), new BigDecimal("59.99")));
  }

  @Test
  void noCashLegMeansNoCustomerPaid() {
    assertThrows(ValidationException.class, () -> CashChange.of(BigDecimal.ZERO, new BigDecimal("100")));
    assertThrows(ValidationException.class, () -> CashChange.of(null, new BigDecimal("100")));
  }

  @Test
  void changeOfTwoThousandOrMoreIsATypo() {
    assertThrows(ValidationException.class, () -> CashChange.of(new BigDecimal("1350"), new BigDecimal("15500")));
    assertThrows(ValidationException.class, () -> CashChange.of(new BigDecimal("10"), new BigDecimal("2010")));
  }

  @Test
  void aTwoThousandNoteOnATenRupeeBillStillWorks() {
    assertEquals(0, new BigDecimal("1990.00").compareTo(CashChange.of(new BigDecimal("10"), new BigDecimal("2000")).changeReturned()));
  }
}
