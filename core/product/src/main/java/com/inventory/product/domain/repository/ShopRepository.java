package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.Shop;
import java.util.Collection;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ShopRepository extends MongoRepository<Shop, String> {

  /**
   * Find a shop by its business ID.
   *
   * @param businessId the business ID to search for
   * @return an Optional containing the shop if found, empty otherwise
   */
  Optional<Shop> findByBusinessId(String businessId);

  /**
   * Find a shop by its initial admin email.
   *
   * @param email the admin email to search for
   * @return an Optional containing the shop if found, empty otherwise
   */
  Optional<Shop> findByInitialAdminEmail(String email);

  /**
   * Find a shop by its contact email.
   *
   * @param email the contact email to search for
   * @return an Optional containing the shop if found, empty otherwise
   */
  Optional<Shop> findByContactEmail(String email);

  /**
   * Find all shops with the given contact email (for multi-shop: same owner can have multiple shops with same email).
   *
   * @param email the contact email to search for
   * @return list of shops with that contact email
   */
  List<Shop> findAllByContactEmail(String email);

  /**
   * Check if a shop with the given business ID exists.
   *
   * @param businessId the business ID to check
   * @return true if a shop with the given business ID exists, false otherwise
   */
  boolean existsByBusinessId(String businessId);

  /**
   * Check if a shop with the given initial admin email exists.
   *
   * @param email the admin email to check
   * @return true if a shop with the given admin email exists, false otherwise
   */
  boolean existsByInitialAdminEmail(String email);

  Optional<Shop> findByReferralCode(String referralCode);

  /** Only the fields referral screens show, for a batch of shops. */
  @Query(value = "{ '_id': { '$in': ?0 } }",
      fields = "{ 'name': 1, 'referralCode': 1, 'contactEmail': 1, 'contactPhone': 1 }")
  List<Shop> findReferralFieldsByShopIdIn(Collection<String> shopIds);

  /** Approved and active shops with only the fields the admin audit list shows. */
  @Query(value = "{ 'status': 'APPROVED', 'active': true }",
      fields = "{ 'name': 1, 'status': 1, 'active': 1, 'contactPhone': 1, 'contactEmail': 1, "
          + "'planId': 1, 'expiryDate': 1, 'createdAt': 1, 'verticalId': 1 }")
  List<Shop> findAdminFieldsApprovedActive();

  /** Every shop with only the fields the admin audit list shows. */
  @Query(value = "{ }",
      fields = "{ 'name': 1, 'status': 1, 'active': 1, 'contactPhone': 1, 'contactEmail': 1, "
          + "'planId': 1, 'expiryDate': 1, 'createdAt': 1, 'verticalId': 1 }")
  List<Shop> findAdminFields();

  /** Only the fields the admin Users audit page shows, for a batch of shops. */
  @Query(value = "{ '_id': { '$in': ?0 } }", fields = "{ 'name': 1, 'status': 1, 'active': 1 }")
  List<Shop> findDirectoryFieldsByShopIdIn(Collection<String> shopIds);
}
