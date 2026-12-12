package com.inventory.user.service.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.user.domain.repository.InvitationRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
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
}
