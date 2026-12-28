package com.inventory.hr.domain.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Team-app-fixes R10: a profile change request holds a name and a phone, before and after, and
 * the decision; never pay, bank, documents or the photo. A new field is added here on purpose.
 */
class ProfileChangeRequestSchemaTest {

  private static final Set<String> REQUEST_FIELDS = Set.of("id", "shopId", "employeeId", "userId",
      "requested", "before", "status", "createdAt", "updatedAt", "decidedAt", "decidedByUserId",
      "note");

  private static final Set<String> DETAILS_FIELDS = Set.of("name", "phone");

  private static Set<String> fieldNames(Class<?> c) {
    return Arrays.stream(c.getDeclaredFields())
        .filter(f -> !Modifier.isStatic(f.getModifiers()))
        .map(Field::getName)
        .collect(Collectors.toCollection(TreeSet::new));
  }

  @Test
  void theRequestHasExactlyTheKnownFields() {
    assertEquals(new TreeSet<>(REQUEST_FIELDS), fieldNames(ProfileChangeRequest.class));
    assertEquals(new TreeSet<>(DETAILS_FIELDS), fieldNames(ProfileChangeRequest.Details.class));
  }

  @Test
  void thePhoneStaysOutOfToString() {
    ProfileChangeRequest.Details d = new ProfileChangeRequest.Details("Priya", "9876543210");
    assertFalse(d.toString().contains("9876543210"));
  }
}
