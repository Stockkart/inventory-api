package com.inventory.user.service.api;

import com.inventory.user.api.ShopTeam;
import com.inventory.user.domain.model.InvitationStatus;
import com.inventory.user.domain.repository.InvitationRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
import org.springframework.stereotype.Service;
import com.inventory.user.service.UserShopMembershipService;
import java.util.Collection;
import java.util.Map;


/** {@link ShopTeam} over the membership and invitation repositories: two existence checks at most. */
@Service
public class ShopTeamImpl implements ShopTeam {

  private final UserShopMembershipRepository membershipRepository;
  private final InvitationRepository invitationRepository;
  private final UserShopMembershipService membershipService;

  public ShopTeamImpl(UserShopMembershipRepository membershipRepository,
      InvitationRepository invitationRepository,
      UserShopMembershipService membershipService) {
    this.membershipRepository = membershipRepository;
    this.invitationRepository = invitationRepository;
    this.membershipService = membershipService;
  }

  @Override
  public Map<String, String> namesOf(Collection<String> userIds) {
    return membershipService.namesOf(userIds);
  }

  @Override
  public boolean hasStaff(String shopId, String userId) {
    if (shopId == null || userId == null) {
      return false;
    }
    return membershipRepository.existsByShopIdAndActiveTrueAndUserIdNot(shopId, userId)
        || invitationRepository.existsByShopIdAndStatus(shopId, InvitationStatus.PENDING.name());
  }
}
