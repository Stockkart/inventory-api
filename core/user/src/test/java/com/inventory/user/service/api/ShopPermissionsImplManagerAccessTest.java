package com.inventory.user.service.api;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.BaseException;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.domain.model.UserShopMembership;
import com.inventory.user.domain.repository.ShopRbacPolicyRepository;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
import com.inventory.user.service.RbacService;
import com.inventory.user.service.UserShopMembershipService;
import com.inventory.user.validation.UserValidator;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * {@code hasManagerAccess}: owner, admin or manager, decided by the real {@link RbacService} rule
 * that {@code requireStockCorrectionApproval} uses.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShopPermissionsImplManagerAccessTest {

  private static final String SHOP = "shop-1";

  @Mock private ShopRbacPolicyRepository policyRepository;
  @Mock private UserShopMembershipRepository membershipRepository;
  @Mock private UserAccountRepository userAccountRepository;
  @Mock private UserShopMembershipService membershipService;
  @Mock private UserValidator userValidator;
  @InjectMocks private RbacService rbacService;

  private ShopPermissionsImpl permissions;

  @BeforeEach
  void setUp() {
    when(policyRepository.findByShopId(SHOP)).thenReturn(Optional.empty());
    permissions = new ShopPermissionsImpl(membershipService, rbacService);
  }

  private String member(UserRole role) {
    String userId = role.name().toLowerCase() + "-1";
    UserAccount account = new UserAccount();
    account.setUserId(userId);
    account.setRole(role);
    when(userAccountRepository.findById(userId)).thenReturn(Optional.of(account));
    UserShopMembership membership = new UserShopMembership();
    membership.setUserId(userId);
    membership.setShopId(SHOP);
    membership.setRole(role);
    membership.setRelationship(UserShopMembershipService.RELATIONSHIP_INVITED);
    membership.setActive(true);
    when(membershipRepository.findByUserIdAndShopIdAndActiveTrue(userId, SHOP))
        .thenReturn(Optional.of(membership));
    when(membershipService.hasAccess(userId, SHOP)).thenReturn(true);
    return userId;
  }

  private String legacyOwner() {
    UserAccount account = new UserAccount();
    account.setUserId("owner-1");
    account.setShopId(SHOP);
    account.setRole(UserRole.OWNER);
    when(userAccountRepository.findById("owner-1")).thenReturn(Optional.of(account));
    when(membershipRepository.findByUserIdAndShopIdAndActiveTrue("owner-1", SHOP))
        .thenReturn(Optional.empty());
    when(membershipService.hasAccess("owner-1", SHOP)).thenReturn(true);
    return "owner-1";
  }

  @Test
  void theOwnerAnAdminAndAManagerHaveIt() {
    assertTrue(permissions.hasManagerAccess(SHOP, legacyOwner()));
    assertTrue(permissions.hasManagerAccess(SHOP, member(UserRole.OWNER)));
    assertTrue(permissions.hasManagerAccess(SHOP, member(UserRole.ADMIN)));
    assertTrue(permissions.hasManagerAccess(SHOP, member(UserRole.MANAGER)));
  }

  @Test
  void aCashierAndAWorkerDoNot() {
    assertFalse(permissions.hasManagerAccess(SHOP, member(UserRole.CASHIER)));
    assertFalse(permissions.hasManagerAccess(SHOP, member(UserRole.WORKER)));
  }

  @Test
  void aUserWithNoAccessToTheShopDoesNotAndNothingIsThrown() {
    when(membershipService.hasAccess("stranger-1", SHOP)).thenReturn(false);

    assertFalse(permissions.hasManagerAccess(SHOP, "stranger-1"));
  }

  @Test
  void itAgreesWithTheStockCorrectionApprovalRule() {
    for (UserRole role : new UserRole[] {UserRole.OWNER, UserRole.ADMIN, UserRole.MANAGER, UserRole.CASHIER}) {
      String userId = member(role);
      boolean allowed = permissions.hasManagerAccess(SHOP, userId);
      if (allowed) {
        assertDoesNotThrow(() -> rbacService.requireStockCorrectionApproval(userId, SHOP), role.name());
      } else {
        assertThrows(
            BaseException.class, () -> rbacService.requireStockCorrectionApproval(userId, SHOP), role.name());
      }
      assertEquals(role != UserRole.CASHIER, allowed, role.name());
    }
  }
}
