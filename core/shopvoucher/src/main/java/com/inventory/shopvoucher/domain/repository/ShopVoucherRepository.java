package com.inventory.shopvoucher.domain.repository;

import com.inventory.shopvoucher.domain.model.ShopVoucher;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ShopVoucherRepository extends MongoRepository<ShopVoucher, String> {

  List<ShopVoucher> findByShopId(String shopId);
}
