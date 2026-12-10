package com.inventory.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.repository.UserAccountRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

@ExtendWith(MockitoExtension.class)
class UserEmailLookupTest {

  @Mock private UserAccountRepository userAccountRepository;
  @Mock private MongoTemplate mongoTemplate;
  @InjectMocks private UserEmailLookup lookup;

  private static UserAccount account(String email) {
    UserAccount a = new UserAccount();
    a.setEmail(email);
    return a;
  }

  @Test
  void exactMatchWins() {
    UserAccount a = account("foo@x.com");
    when(userAccountRepository.findByEmail("foo@x.com")).thenReturn(Optional.of(a));

    assertEquals(Optional.of(a), lookup.find(" foo@x.com "));
    verifyNoInteractions(mongoTemplate);
  }

  @Test
  void caseInsensitiveSingleMatchUsed() {
    UserAccount a = account("Foo@x.com");
    when(userAccountRepository.findByEmail("FOO@x.com")).thenReturn(Optional.empty());
    when(mongoTemplate.find(any(Query.class), eq(UserAccount.class))).thenReturn(List.of(a));

    assertEquals(Optional.of(a), lookup.find("FOO@x.com"));
  }

  @Test
  void twoCaseVariantsReturnEmptyButStillExist() {
    when(userAccountRepository.findByEmail("foo@x.com")).thenReturn(Optional.empty());
    when(mongoTemplate.find(any(Query.class), eq(UserAccount.class)))
        .thenReturn(List.of(account("Foo@x.com"), account("FOO@x.com")));

    assertTrue(lookup.find("foo@x.com").isEmpty());
    assertTrue(lookup.exists("foo@x.com"));
  }

  @Test
  void existsFalseWhenNothingMatches() {
    when(userAccountRepository.findByEmail("a@x.com")).thenReturn(Optional.empty());
    when(mongoTemplate.find(any(Query.class), eq(UserAccount.class))).thenReturn(List.of());

    assertFalse(lookup.exists("a@x.com"));
    assertTrue(lookup.find("a@x.com").isEmpty());
  }

  @Test
  void nullOrBlankReturnsEmpty() {
    assertTrue(lookup.find(null).isEmpty());
    assertTrue(lookup.find("  ").isEmpty());
    assertFalse(lookup.exists(null));
    assertFalse(lookup.exists(""));
    verify(userAccountRepository, never()).findByEmail(any());
    verifyNoInteractions(mongoTemplate);
  }
}
