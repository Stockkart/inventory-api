package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.CafeTable;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CafeTableRepository extends MongoRepository<CafeTable, String> {

  List<CafeTable> findByShopIdOrderBySortOrderAscNameKeyAsc(String shopId);

  Optional<CafeTable> findByIdAndShopId(String id, String shopId);

  boolean existsByShopIdAndNameKey(String shopId, String nameKey);

  long countByShopId(String shopId);

  Optional<CafeTable> findByQrToken(String qrToken);
}
