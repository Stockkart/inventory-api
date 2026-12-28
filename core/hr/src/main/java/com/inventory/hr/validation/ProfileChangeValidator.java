package com.inventory.hr.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Request shapes of the profile change screens (team-app-fixes R10). */
@Component
public class ProfileChangeValidator {

  static final int MAX_NOTE = 500;

  /**
   * The approver's note, trimmed; null when blank.
   *
   * @throws ValidationException when longer than {@value #MAX_NOTE} characters
   */
  public String note(String note) {
    if (!StringUtils.hasText(note)) {
      return null;
    }
    String trimmed = note.trim();
    if (trimmed.length() > MAX_NOTE) {
      throw new ValidationException("The note may have at most " + MAX_NOTE + " characters");
    }
    return trimmed;
  }

  /**
   * The list filter; blank means PENDING.
   *
   * @throws ValidationException for a value that is not a {@link ProfileChangeStatus}
   */
  public ProfileChangeStatus status(String status) {
    if (!StringUtils.hasText(status)) {
      return ProfileChangeStatus.PENDING;
    }
    try {
      return ProfileChangeStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new ValidationException("Unknown status: " + status);
    }
  }
}
