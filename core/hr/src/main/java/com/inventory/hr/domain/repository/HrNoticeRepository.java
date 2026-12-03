package com.inventory.hr.domain.repository;

import com.inventory.hr.domain.model.HrNotice;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface HrNoticeRepository extends MongoRepository<HrNotice, String> {

  Optional<HrNotice> findByShopIdAndId(String shopId, String id);
}
