package com.inventory.hr.domain.repository;

import com.inventory.hr.domain.model.ProfileChangeRequest;
import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import java.util.Optional;
import org.springframework.data.mongodb.repository.Meta;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

/** Path ids are read through {@link #findByShopIdAndId}; lists use MongoTemplate. */
@Repository
public interface ProfileChangeRequestRepository
    extends MongoRepository<ProfileChangeRequest, String> {

  @Meta(maxExecutionTimeMs = 3_000)
  Optional<ProfileChangeRequest> findByShopIdAndId(String shopId, String id);

  /** The employee's open request ({@code shop_employee_open_unique}). */
  @Meta(maxExecutionTimeMs = 3_000)
  Optional<ProfileChangeRequest> findFirstByShopIdAndEmployeeIdAndStatus(String shopId,
      String employeeId, ProfileChangeStatus status);
}
