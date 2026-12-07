package com.inventory.user.service;

import org.springframework.test.util.ReflectionTestUtils;

/** Test helper: removes the optional directory ports from a service under test. */
final class ReflectionHelper {

  private ReflectionHelper() {}

  static void clearPorts(Object service) {
    ReflectionTestUtils.setField(service, "shopDirectoryPort", null);
    ReflectionTestUtils.setField(service, "hrEmployeeDirectoryPort", null);
  }
}
