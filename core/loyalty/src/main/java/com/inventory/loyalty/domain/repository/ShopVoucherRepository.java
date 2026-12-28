package com.inventory.loyalty.domain.repository;

import com.inventory.loyalty.domain.model.ShopVoucher;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ShopVoucherRepository extends MongoRepository<ShopVoucher, String> {

  List<ShopVoucher> findByShopId(String shopId);
}
