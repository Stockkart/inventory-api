package com.inventory.hr.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import org.junit.jupiter.api.Test;

/** The approver's note and the list filter of the profile change screens (team-app-fixes R10). */
class ProfileChangeValidatorTest {

  private final ProfileChangeValidator validator = new ProfileChangeValidator();

  @Test
  void aNoteIsTrimmedABlankOneIsNoneAndALongOneIsRefused() {
    assertEquals("use your full name", validator.note("  use your full name "));
    assertNull(validator.note("   "));
    assertNull(validator.note(null));
    assertEquals(500, validator.note("x".repeat(500)).length());
    assertThrows(ValidationException.class, () -> validator.note("x".repeat(501)));
  }

  @Test
  void theStatusDefaultsToPendingAndAnUnknownOneIsRefused() {
    assertEquals(ProfileChangeStatus.PENDING, validator.status(null));
    assertEquals(ProfileChangeStatus.PENDING, validator.status(" "));
    assertEquals(ProfileChangeStatus.REJECTED, validator.status(" rejected "));
    assertThrows(ValidationException.class, () -> validator.status("LOST"));
  }
}
