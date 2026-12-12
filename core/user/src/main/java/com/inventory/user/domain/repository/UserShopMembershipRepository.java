package com.inventory.user.domain.repository;

import com.inventory.user.domain.model.UserShopMembership;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserShopMembershipRepository extends MongoRepository<UserShopMembership, String> {

  List<UserShopMembership> findByUserIdAndActiveTrue(String userId);

  List<UserShopMembership> findByShopIdAndActiveTrue(String shopId);

  List<UserShopMembership> findByShopIdInAndRelationshipAndActiveTrue(Collection<String> shopIds, String relationship);

  Optional<UserShopMembership> findByUserIdAndShopIdAndActiveTrue(String userId, String shopId);

  /** Every membership, active and ended, of the given users (admin audit). */
  List<UserShopMembership> findByUserIdIn(Collection<String> userIds);

  /** Every membership, active and ended, in the given shops (admin audit). */
  List<UserShopMembership> findByShopIdIn(Collection<String> shopIds);

  boolean existsByUserIdAndShopIdAndActiveTrue(String userId, String shopId);

  /** True when the shop has an active member other than this user (guided-tour R5.2). */
  boolean existsByShopIdAndActiveTrueAndUserIdNot(String shopId, String userId);
}
