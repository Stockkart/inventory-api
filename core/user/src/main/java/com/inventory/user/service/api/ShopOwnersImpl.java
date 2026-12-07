package com.inventory.user.service.api;

import com.inventory.user.api.ShopOwners;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserShopMembership;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
import com.inventory.user.service.UserShopMembershipService;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** {@link ShopOwners} over the membership and account repositories: two reads per call. */
@Service
public class ShopOwnersImpl implements ShopOwners {

  private static final Comparator<UserShopMembership> EARLIEST_JOINED_FIRST = Comparator
      .comparing(UserShopMembership::getJoinedAt, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
      .thenComparing(UserShopMembership::getUserId, Comparator.nullsLast(Comparator.<String>naturalOrder()));

  private final UserShopMembershipRepository membershipRepository;
  private final UserAccountRepository userAccountRepository;

  public ShopOwnersImpl(UserShopMembershipRepository membershipRepository,
      UserAccountRepository userAccountRepository) {
    this.membershipRepository = membershipRepository;
    this.userAccountRepository = userAccountRepository;
  }

  @Override
  public Map<String, ShopOwner> ownersOf(Collection<String> shopIds) {
    if (shopIds == null || shopIds.isEmpty()) {
      return Map.of();
    }
    List<UserShopMembership> owned = membershipRepository.findByShopIdInAndRelationshipAndActiveTrue(
        shopIds, UserShopMembershipService.RELATIONSHIP_OWNER);
    // One owner per shop; with two active owners the earliest joined wins.
    Map<String, UserShopMembership> ownerMembership = new LinkedHashMap<>();
    owned.stream().sorted(EARLIEST_JOINED_FIRST).forEach(m -> ownerMembership.putIfAbsent(m.getShopId(), m));
    if (ownerMembership.isEmpty()) {
      return Map.of();
    }
    Set<String> userIds = new LinkedHashSet<>();
    ownerMembership.values().forEach(m -> userIds.add(m.getUserId()));
    Map<String, UserAccount> users = new HashMap<>();
    userAccountRepository.findAllById(userIds).forEach(u -> users.put(u.getUserId(), u));

    Map<String, ShopOwner> result = new LinkedHashMap<>();
    ownerMembership.forEach((shopId, m) -> {
      UserAccount u = users.get(m.getUserId());
      if (u != null) {
        result.put(shopId, new ShopOwner(u.getUserId(), u.getName(), u.getPhone(), u.getEmail()));
      }
    });
    return result;
  }
}
