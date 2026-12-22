package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.BarcodePool;
import com.inventory.product.domain.model.enums.BarcodePoolStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface BarcodePoolRepository extends MongoRepository<BarcodePool, String> {

  Optional<BarcodePool> findByShopIdAndCode(String shopId, String code);

  List<BarcodePool> findByShopIdAndCodeIn(String shopId, Collection<String> codes);

  List<BarcodePool> findByShopIdAndStatus(String shopId, BarcodePoolStatus status, Pageable pageable);

  List<BarcodePool> findByShopId(String shopId, Pageable pageable);

  Optional<BarcodePool> findByShopIdAndProductId(String shopId, String productId);

  /** Every pool row attached to this product (a product's code can change, leaving older rows). */
  List<BarcodePool> findAllByShopIdAndProductId(String shopId, String productId);

  @Query("{ 'shopId': ?0, '$or': [ " +
      "{ 'code': { '$regex': ?1, '$options': 'i' } }, " +
      "{ 'labelName': { '$regex': ?1, '$options': 'i' } }, " +
      "{ 'labelCompany': { '$regex': ?1, '$options': 'i' } } " +
      "] }")
  List<BarcodePool> searchByShopIdAndQuery(String shopId, String query, Pageable pageable);

  /** {@link #searchByShopIdAndQuery} limited to one status. */
  @Query("{ 'shopId': ?0, 'status': ?1, '$or': [ " +
      "{ 'code': { '$regex': ?2, '$options': 'i' } }, " +
      "{ 'labelName': { '$regex': ?2, '$options': 'i' } }, " +
      "{ 'labelCompany': { '$regex': ?2, '$options': 'i' } } " +
      "] }")
  List<BarcodePool> searchByShopIdAndStatusAndQuery(
      String shopId, BarcodePoolStatus status, String query, Pageable pageable);

  /** UNUSED rows a non-owner asked the owner to delete (served by {@code shop_status_idx}). */
  @Query("{ 'shopId': ?0, 'status': 'UNUSED', 'deleteRequestedAt': { '$ne': null } }")
  List<BarcodePool> findDeleteRequestedByShopId(String shopId, Pageable pageable);

  /** {@link #findDeleteRequestedByShopId} matching code or sticker text, in one query. */
  @Query("{ 'shopId': ?0, 'status': 'UNUSED', 'deleteRequestedAt': { '$ne': null }, '$or': [ " +
      "{ 'code': { '$regex': ?1, '$options': 'i' } }, " +
      "{ 'labelName': { '$regex': ?1, '$options': 'i' } }, " +
      "{ 'labelCompany': { '$regex': ?1, '$options': 'i' } } " +
      "] }")
  List<BarcodePool> searchDeleteRequestedByShopIdAndQuery(
      String shopId, String query, Pageable pageable);

  /** Permanently removes the given codes that are still in {@code status}; returns how many. */
  long deleteByShopIdAndStatusAndCodeIn(
      String shopId, BarcodePoolStatus status, Collection<String> codes);
}
