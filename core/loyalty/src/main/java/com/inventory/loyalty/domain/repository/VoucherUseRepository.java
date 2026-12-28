package com.inventory.loyalty.domain.repository;

import com.inventory.loyalty.domain.model.VoucherUse;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface VoucherUseRepository extends MongoRepository<VoucherUse, String> {

  long countByVoucherIdAndPhone(String voucherId, String phone);
}
