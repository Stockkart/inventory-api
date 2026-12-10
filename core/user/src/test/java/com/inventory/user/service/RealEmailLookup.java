package com.inventory.user.service;

import static org.mockito.Mockito.mock;

import com.inventory.user.domain.repository.UserAccountRepository;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/** Test helper: the real {@link UserEmailLookup} over a mocked repository, wired into AuthService. */
final class RealEmailLookup {

  private RealEmailLookup() {}

  static void into(AuthService authService, UserAccountRepository repository) {
    UserEmailLookup lookup = new UserEmailLookup();
    ReflectionTestUtils.setField(lookup, "userAccountRepository", repository);
    ReflectionTestUtils.setField(lookup, "mongoTemplate", mock(MongoTemplate.class));
    ReflectionTestUtils.setField(authService, "userEmailLookup", lookup);
  }
}
