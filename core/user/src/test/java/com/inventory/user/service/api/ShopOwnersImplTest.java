package com.inventory.user.service.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.user.api.ShopOwners.ShopOwner;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserShopMembership;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ShopOwnersImplTest {

  private UserShopMembershipRepository memberships;
  private UserAccountRepository accounts;
  private ShopOwnersImpl owners;

  @BeforeEach
  void setUp() {
    memberships = mock(UserShopMembershipRepository.class);
    accounts = mock(UserAccountRepository.class);
    owners = new ShopOwnersImpl(memberships, accounts);
  }

  @Test
  void ownersOfReadsOnceForManyShops() {
    when(memberships.findByShopIdInAndRelationshipAndActiveTrue(any(), any()))
        .thenReturn(List.of(membership("S1", "U1", "2026-01-01T00:00:00Z"),
            membership("S2", "U2", "2026-01-01T00:00:00Z"), membership("S3", "U1", "2026-01-01T00:00:00Z")));
    when(accounts.findAllById(any())).thenReturn(List.of(user("U1", "Asha"), user("U2", "Ravi")));

    Map<String, ShopOwner> result = owners.ownersOf(List.of("S1", "S2", "S3", "S4"));

    verify(memberships, times(1)).findByShopIdInAndRelationshipAndActiveTrue(any(), any());
    verify(accounts, times(1)).findAllById(any());
    assertEquals(Set.of("S1", "S2", "S3"), result.keySet());
    assertEquals(new ShopOwner("U1", "Asha", "9111", "u1@x.in"), result.get("S1"));
    assertEquals("Ravi", result.get("S2").name());
    assertEquals("U1", result.get("S3").userId());
  }

  @Test
  void shopWithoutOwnerMembershipIsAbsent() {
    when(memberships.findByShopIdInAndRelationshipAndActiveTrue(any(), any()))
        .thenReturn(List.of(membership("S1", "U1", "2026-01-01T00:00:00Z")));
    when(accounts.findAllById(any())).thenReturn(List.of(user("U1", "Asha")));

    Map<String, ShopOwner> result = owners.ownersOf(List.of("S1", "S2"));

    assertTrue(result.containsKey("S1"));
    assertFalse(result.containsKey("S2"));
  }

  @Test
  void endedOwnerMembershipIsIgnored() {
    // the repository query is active-only; assert it asks for exactly that
    when(memberships.findByShopIdInAndRelationshipAndActiveTrue(any(), any())).thenReturn(List.of());

    Map<String, ShopOwner> result = owners.ownersOf(List.of("S1"));

    assertTrue(result.isEmpty());
    verify(memberships).findByShopIdInAndRelationshipAndActiveTrue(any(), eq("OWNER"));
    verifyNoInteractions(accounts);
  }

  @Test
  void twoActiveOwnersPickEarliestJoined() {
    when(memberships.findByShopIdInAndRelationshipAndActiveTrue(any(), any()))
        .thenReturn(List.of(membership("S1", "U2", "2026-03-01T00:00:00Z"),
            membership("S1", "U1", "2026-01-01T00:00:00Z")));
    when(accounts.findAllById(any())).thenReturn(List.of(user("U1", "Asha"), user("U2", "Ravi")));

    assertEquals("U1", owners.ownersOf(List.of("S1")).get("S1").userId());
  }

  @Test
  void emptyOrNullShopIdsMakeNoReads() {
    assertTrue(owners.ownersOf(null).isEmpty());
    assertTrue(owners.ownersOf(List.of()).isEmpty());
    verifyNoInteractions(memberships, accounts);
  }

  private static UserShopMembership membership(String shopId, String userId, String joined) {
    UserShopMembership m = new UserShopMembership();
    m.setShopId(shopId);
    m.setUserId(userId);
    m.setRelationship("OWNER");
    m.setActive(true);
    m.setJoinedAt(Instant.parse(joined));
    return m;
  }

  private static UserAccount user(String id, String name) {
    UserAccount u = new UserAccount();
    u.setUserId(id);
    u.setName(name);
    u.setPhone("9111");
    u.setEmail(id.toLowerCase() + "@x.in");
    u.setPassword("secret");
    return u;
  }
}
