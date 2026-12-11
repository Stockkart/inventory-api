package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.ShopAssetBlob;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ShopAssetBlobRepository extends MongoRepository<ShopAssetBlob, String> {}
