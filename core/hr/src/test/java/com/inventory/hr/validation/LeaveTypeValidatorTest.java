package com.inventory.hr.validation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.rest.dto.request.SaveLeaveTypeRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** "Max days in a row" is empty or 1–90 (team-app-fixes R9.1). */
class LeaveTypeValidatorTest {

  private final LeaveTypeValidator validator = new LeaveTypeValidator();

  private static SaveLeaveTypeRequest casual(Integer max) {
    SaveLeaveTypeRequest r = new SaveLeaveTypeRequest();
    r.setName("Casual");
    r.setPaid(true);
    r.setMaxConsecutiveDays(max);
    return r;
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 3, 90})
  void aLimitFromOneToNinetyIsAccepted(int max) {
    assertDoesNotThrow(() -> validator.validate(casual(max)));
  }

  @Test
  void noLimitIsAccepted() {
    assertDoesNotThrow(() -> validator.validate(casual(null)));
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1, 91, 365})
  void aLimitOutsideOneToNinetyIsRefused(int max) {
    ValidationException e = assertThrows(ValidationException.class,
        () -> validator.validate(casual(max)));
    assertEquals("Max days in a row must be between 1 and 90, or empty for no limit",
        e.getMessage());
  }
}
