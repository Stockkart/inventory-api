package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ShopInvoiceSettingsRepository
    extends MongoRepository<ShopInvoiceSettingsDocument, String> {

  Optional<ShopInvoiceSettingsDocument> findByShopId(String shopId);

  /** True when invoice settings were saved for the shop at least once (guided-tour R5.2). */
  boolean existsByShopId(String shopId);
}
