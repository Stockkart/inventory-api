package com.inventory.hr.validation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import com.inventory.hr.domain.model.enums.PayType;
import com.inventory.hr.rest.dto.request.AddSalaryRevisionRequest;
import com.inventory.hr.rest.dto.request.SaveEmployeeRequest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EmployeeValidatorTest {

  private final EmployeeValidator validator = new EmployeeValidator();

  private static SaveEmployeeRequest valid() {
    SaveEmployeeRequest r = new SaveEmployeeRequest();
    r.setName("Ravi");
    r.setCode("EMP-001");
    r.setJoinDate("2025-04-01");
    return r;
  }

  @ParameterizedTest
  @ValueSource(strings = {"HDFC0001234", "SBIN0ABC123", "ICIC0000001"})
  void validIfscCodesMatch(String ifsc) {
    assertTrue(EmployeeValidator.IFSC.matcher(ifsc).matches());
  }

  @ParameterizedTest
  @ValueSource(strings = {"HDFC1001234", "HDF0001234", "hdfc0001234", "HDFC00012345", "1234056789A"})
  void invalidIfscCodesDoNotMatch(String ifsc) {
    assertFalse(EmployeeValidator.IFSC.matcher(ifsc).matches());
  }

  @ParameterizedTest
  @ValueSource(strings = {"ravi@okaxis", "ravi.kumar-1@ybl", "r_9@paytm"})
  void validUpiIdsMatch(String upi) {
    assertTrue(EmployeeValidator.UPI.matcher(upi).matches());
  }

  @ParameterizedTest
  @ValueSource(strings = {"r@okaxis", "ravi@", "ravi@o", "ravi@ok1", "ravi okaxis", "@okaxis"})
  void invalidUpiIdsDoNotMatch(String upi) {
    assertFalse(EmployeeValidator.UPI.matcher(upi).matches());
  }

  @Test
  void aMinimalEmployeeIsValid() {
    assertDoesNotThrow(() -> validator.validate(valid(), true));
  }

  @Test
  void joinDateIsRequiredAndMustBeADateOnCreateAndUpdate() {
    for (boolean creating : new boolean[] {true, false}) {
      for (String bad : new String[] {null, " ", "26-10-2026", "2026-02-30"}) {
        SaveEmployeeRequest r = valid();
        r.setJoinDate(bad);
        ValidationException ex = assertThrows(ValidationException.class,
            () -> validator.validate(r, creating));
        if (bad == null || bad.isBlank()) {
          assertEquals("Join date is required", ex.getMessage());
        }
      }
    }
  }

  @Test
  void nameIsRequiredAndCodeOnUpdate() {
    SaveEmployeeRequest noName = valid();
    noName.setName(" ");
    assertThrows(ValidationException.class, () -> validator.validate(noName, true));

    SaveEmployeeRequest noCode = valid();
    noCode.setCode(null);
    assertDoesNotThrow(() -> validator.validate(noCode, true));
    assertThrows(ValidationException.class, () -> validator.validate(noCode, false));
  }

  @Test
  void bankPaymentNeedsAValidAccountAndIfsc() {
    SaveEmployeeRequest r = valid();
    r.setPaymentMethod(HrPaymentMethod.BANK);
    r.setBankAccountNumber("123456789012");
    assertThrows(ValidationException.class, () -> validator.validate(r, true));
    r.setIfsc("hdfc0001234"); // lower case is upper-cased before the check
    assertDoesNotThrow(() -> validator.validate(r, true));
    r.setBankAccountNumber("12AB");
    ValidationException e =
        assertThrows(ValidationException.class, () -> validator.validate(r, true));
    assertFalse(e.getMessage().contains("12AB"), "messages never echo the account number");
  }

  @Test
  void upiPaymentNeedsAValidUpiId() {
    SaveEmployeeRequest r = valid();
    r.setPaymentMethod(HrPaymentMethod.UPI);
    assertThrows(ValidationException.class, () -> validator.validate(r, true));
    r.setUpiId("ravi@okaxis");
    assertDoesNotThrow(() -> validator.validate(r, true));
  }

  @Test
  void payOnCreateNeedsATypeAndAPositiveAmountInPaise() {
    SaveEmployeeRequest r = valid();
    r.setSalaryAmount(new BigDecimal("14500"));
    assertThrows(ValidationException.class, () -> validator.validate(r, true));
    r.setPayType(PayType.MONTHLY);
    assertDoesNotThrow(() -> validator.validate(r, true));
    r.setSalaryAmount(new BigDecimal("100.005"));
    assertThrows(ValidationException.class, () -> validator.validate(r, true));
    r.setSalaryAmount(BigDecimal.ZERO);
    assertThrows(ValidationException.class, () -> validator.validate(r, true));
  }

  @Test
  void ownHoursNeedBothEndsInOrder() {
    SaveEmployeeRequest r = valid();
    r.setWorkStart("10:00");
    assertThrows(ValidationException.class, () -> validator.validate(r, true));
    // 10:00 to 09:00 the next morning is 23 hours: longer than 16 (employee-shifts D9)
    r.setWorkEnd("09:00");
    assertThrows(ValidationException.class, () -> validator.validate(r, true));
    r.setWorkEnd("10:00");
    assertThrows(ValidationException.class, () -> validator.validate(r, true));
    r.setWorkEnd("18:00");
    assertDoesNotThrow(() -> validator.validate(r, true));
  }

  @Test
  void ownNightHoursEndTheNextMorningWithinSixteenHours() {
    SaveEmployeeRequest r = valid();
    r.setWorkStart("22:00");
    r.setWorkEnd("06:00");
    assertDoesNotThrow(() -> validator.validate(r, true));
    r.setWorkStart("14:00");
    assertDoesNotThrow(() -> validator.validate(r, true));
    r.setWorkStart("13:59");
    assertEquals("Own working hours may be at most 16 hours long",
        assertThrows(ValidationException.class, () -> validator.validate(r, true)).getMessage());
  }

  @Test
  void exitDateIsRequiredAndNotBeforeJoining() {
    assertThrows(ValidationException.class, () -> validator.validateExit(null, "2025-04-01"));
    assertThrows(ValidationException.class,
        () -> validator.validateExit("2025-03-31", "2025-04-01"));
    assertDoesNotThrow(() -> validator.validateExit("2025-04-01", "2025-04-01"));
    assertDoesNotThrow(() -> validator.validateExit("2025-04-01", null));
  }

  @Test
  void aRevisionNeedsAMonth() {
    AddSalaryRevisionRequest r = new AddSalaryRevisionRequest();
    r.setEffectiveFrom("2025-4");
    r.setPayType(PayType.DAILY);
    r.setAmount(new BigDecimal("600"));
    assertThrows(ValidationException.class, () -> validator.validateRevision(r));
    r.setEffectiveFrom("2025-04");
    assertDoesNotThrow(() -> validator.validateRevision(r));
  }

  @Test
  void aRevisionMayCarryItsOwnStructureThatMustFitTheSalaryButNotForADailyWage() {
    com.inventory.hr.rest.dto.request.AddSalaryRevisionRequest r =
        new com.inventory.hr.rest.dto.request.AddSalaryRevisionRequest();
    r.setEffectiveFrom("2026-12");
    r.setPayType(com.inventory.hr.domain.model.enums.PayType.ANNUAL);
    r.setAmount(new java.math.BigDecimal("360000"));
    org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> validator.validateRevision(r));
    // 30,000 a month: Basic 15,000 + Conveyance 1,600 fits
    r.setStructure(new com.inventory.hr.domain.model.SalaryStructure(null, 50, 0,
        new java.util.ArrayList<>(java.util.List.of(
            new com.inventory.hr.domain.model.SalaryStructure.Allowance("Conveyance",
                new java.math.BigDecimal("1600"))))));
    org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> validator.validateRevision(r));
    // Basic 15,000 + 20,000 of allowance does not
    r.getStructure().getAllowances().get(0).setAmount(new java.math.BigDecimal("20000"));
    org.junit.jupiter.api.Assertions.assertThrows(
        com.inventory.common.exception.ValidationException.class,
        () -> validator.validateRevision(r));
    r.getStructure().getAllowances().clear();
    r.setPayType(com.inventory.hr.domain.model.enums.PayType.DAILY);
    r.setAmount(new java.math.BigDecimal("600"));
    org.junit.jupiter.api.Assertions.assertThrows(
        com.inventory.common.exception.ValidationException.class,
        () -> validator.validateRevision(r));
  }

  @Test
  void uanHasTwelveDigitsAndTheEsiNumberTenOrSeventeen() {
    SaveEmployeeRequest r = valid();
    r.setStatutory(new com.inventory.hr.domain.model.Employee.Statutory(false, false, true,
        "1002 0030 0400", "31-00123456"));
    assertDoesNotThrow(() -> validator.validate(r, true));
    r.getStatutory().setEsiNumber("31001234560012345");
    assertDoesNotThrow(() -> validator.validate(r, true));
    r.getStatutory().setUan("10020030040");
    ValidationException uan = assertThrows(ValidationException.class,
        () -> validator.validate(r, true));
    assertEquals("UAN must have 12 digits", uan.getMessage());
    r.getStatutory().setUan(null);
    r.getStatutory().setEsiNumber("12345");
    ValidationException esi = assertThrows(ValidationException.class,
        () -> validator.validate(r, true));
    assertEquals("ESI number must have 10 or 17 digits", esi.getMessage());
  }

  @Test
  void anOwnBreakIsCheckedFieldByField() {
    assertDoesNotThrow(() -> EmployeeValidator.validateBreakOverride(null, null, null));
    assertDoesNotThrow(() -> EmployeeValidator.validateBreakOverride("14:00", null, null));
    assertDoesNotThrow(() -> EmployeeValidator.validateBreakOverride(null, 30, 5));
    assertThrows(ValidationException.class,
        () -> EmployeeValidator.validateBreakOverride("2pm", null, null));
    assertThrows(ValidationException.class,
        () -> EmployeeValidator.validateBreakOverride(null, 4, null));
    assertThrows(ValidationException.class,
        () -> EmployeeValidator.validateBreakOverride(null, 181, null));
    assertThrows(ValidationException.class,
        () -> EmployeeValidator.validateBreakOverride(null, null, 61));
  }

  /** employee-shifts S2.2: 1–200 ids and a start date. */
  @Test
  void aShiftChangeNeedsOneToTwoHundredEmployeesAndADate() {
    com.inventory.hr.rest.dto.request.ShiftChangeRequest r =
        new com.inventory.hr.rest.dto.request.ShiftChangeRequest(java.util.List.of("e1"), null,
            "2027-01-04");
    assertDoesNotThrow(() -> validator.validateShiftChange(r));
    r.setFrom("04-01-2027");
    assertThrows(ValidationException.class, () -> validator.validateShiftChange(r));
    r.setFrom("2027-01-04");
    r.setEmployeeIds(java.util.List.of());
    assertThrows(ValidationException.class, () -> validator.validateShiftChange(r));
    r.setEmployeeIds(java.util.Collections.nCopies(201, "e1"));
    assertEquals("Choose at most 200 employees at a time",
        assertThrows(ValidationException.class, () -> validator.validateShiftChange(r))
            .getMessage());
    r.setEmployeeIds(java.util.Collections.nCopies(200, "e1"));
    assertDoesNotThrow(() -> validator.validateShiftChange(r));
    r.setEmployeeIds(java.util.List.of(" "));
    assertThrows(ValidationException.class, () -> validator.validateShiftChange(r));
  }
}
