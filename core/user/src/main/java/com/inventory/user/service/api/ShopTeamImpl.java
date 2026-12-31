package com.inventory.user.service.api;

import com.inventory.user.api.ShopTeam;
import com.inventory.user.domain.model.InvitationStatus;
import com.inventory.user.domain.repository.InvitationRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
import org.springframework.stereotype.Service;
import com.inventory.user.service.UserShopMembershipService;
import com.inventory.user.domain.model.UserShopMembership;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.util.StringUtils;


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
  public List<String> activeLoginNames(String shopId) {
    if (shopId == null) {
      return List.of();
    }
    List<String> userIds =
        membershipRepository.findByShopIdAndActiveTrue(shopId).stream()
            .map(UserShopMembership::getUserId)
            .filter(Objects::nonNull)
            .toList();
    return membershipService.namesOf(userIds).values().stream()
        .filter(StringUtils::hasText)
        .map(String::trim)
        .distinct()
        .sorted(String.CASE_INSENSITIVE_ORDER)
        .toList();
  }

  @Override
  public Optional<Member> member(String shopId, String userId) {
    return membershipRepository.findByUserIdAndShopIdAndActiveTrue(userId, shopId)
        .map(m -> new Member(m.getRole() != null ? m.getRole().name() : null,
            UserShopMembershipService.RELATIONSHIP_OWNER.equals(m.getRelationship())));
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
