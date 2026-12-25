package com.inventory.user.domain.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Team-app-fixes R7.2: an ended session keeps the token's SHA-256, never the token, and nothing
 * about the phone. A new field is added to the allow-list here on purpose.
 */
class EndedSessionSchemaTest {

  private static final Set<String> FIELDS =
      Set.of("tokenHash", "userId", "reason", "endedAt", "expiresAt");

  @Test
  void endedSessionHasExactlyTheKnownFields() {
    Set<String> names = Arrays.stream(EndedSession.class.getDeclaredFields())
        .filter(f -> !Modifier.isStatic(f.getModifiers()))
        .map(Field::getName)
        .collect(Collectors.toCollection(TreeSet::new));
    assertEquals(new TreeSet<>(FIELDS), names);
  }
}
