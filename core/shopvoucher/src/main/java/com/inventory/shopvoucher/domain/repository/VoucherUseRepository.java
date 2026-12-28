package com.inventory.shopvoucher.domain.repository;

import com.inventory.shopvoucher.domain.model.VoucherUse;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface VoucherUseRepository extends MongoRepository<VoucherUse, String> {

}
