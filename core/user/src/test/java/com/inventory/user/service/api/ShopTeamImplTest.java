package com.inventory.user.service.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.user.domain.repository.InvitationRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
import com.inventory.user.api.ShopTeam;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.domain.model.UserShopMembership;
import com.inventory.user.service.UserShopMembershipService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** guided-tour R5.2 (D7): staff = another active member, or an invitation still waiting. */
@ExtendWith(MockitoExtension.class)
class ShopTeamImplTest {

  @Mock private UserShopMembershipRepository membershipRepository;
  @Mock private InvitationRepository invitationRepository;
  @Mock private UserShopMembershipService membershipService;
  @InjectMocks private ShopTeamImpl team;

  @Test
  void anotherActiveMemberIsStaffAndInvitationsAreNotRead() {
    when(membershipRepository.existsByShopIdAndActiveTrueAndUserIdNot("shop-1", "owner-1")).thenReturn(true);

    assertThat(team.hasStaff("shop-1", "owner-1")).isTrue();
    verify(invitationRepository, never()).existsByShopIdAndStatus("shop-1", "PENDING");
  }

  @Test
  void aWaitingInvitationIsStaff() {
    when(membershipRepository.existsByShopIdAndActiveTrueAndUserIdNot("shop-1", "owner-1")).thenReturn(false);
    when(invitationRepository.existsByShopIdAndStatus("shop-1", "PENDING")).thenReturn(true);

    assertThat(team.hasStaff("shop-1", "owner-1")).isTrue();
  }

  @Test
  void anOwnerAloneHasNoStaff() {
    when(membershipRepository.existsByShopIdAndActiveTrueAndUserIdNot("shop-1", "owner-1")).thenReturn(false);
    when(invitationRepository.existsByShopIdAndStatus("shop-1", "PENDING")).thenReturn(false);

    assertThat(team.hasStaff("shop-1", "owner-1")).isFalse();
  }

  @Test
  void noShopOrNoUserIsNoStaffWithoutReading() {
    assertThat(team.hasStaff(null, "owner-1")).isFalse();
    assertThat(team.hasStaff("shop-1", null)).isFalse();
    verifyNoInteractions(membershipRepository, invitationRepository);
  }

  /** cafe-dine-in-ux I6: the captain picker lists the shop's logins by name. */
  @Test
  void activeLoginNamesAreTrimmedSortedAndOnceEach() {
    when(membershipRepository.findByShopIdAndActiveTrue("shop-1"))
        .thenReturn(List.of(member("u1"), member("u2"), member("u3"), member(null)));
    when(membershipService.namesOf(List.of("u1", "u2", "u3")))
        .thenReturn(Map.of("u1", " Ravi", "u2", "asha", "u3", "Ravi"));

    assertThat(team.activeLoginNames("shop-1")).containsExactly("asha", "Ravi");
  }

  @Test
  void noShopHasNoLogins() {
    assertThat(team.activeLoginNames(null)).isEmpty();
    verifyNoInteractions(membershipRepository, membershipService);
  }

  @Test
  void aMemberIsReadWithTheirRoleAndWhetherTheyOwnTheShop() {
    UserShopMembership manager = member("u1");
    manager.setRole(UserRole.MANAGER);
    UserShopMembership owner = member("u2");
    owner.setRelationship("OWNER");
    when(membershipRepository.findByUserIdAndShopIdAndActiveTrue("u1", "shop-1"))
        .thenReturn(Optional.of(manager));
    when(membershipRepository.findByUserIdAndShopIdAndActiveTrue("u2", "shop-1"))
        .thenReturn(Optional.of(owner));

    assertThat(team.member("shop-1", "u1")).contains(new ShopTeam.Member("MANAGER", false));
    assertThat(team.member("shop-1", "u2")).contains(new ShopTeam.Member(null, true));
    assertThat(team.member("shop-1", "nobody")).isEmpty();
  }

  private static UserShopMembership member(String userId) {
    UserShopMembership m = new UserShopMembership();
    m.setUserId(userId);
    return m;
  }
}
