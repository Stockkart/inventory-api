package com.inventory.hr.domain.repository;

import com.inventory.hr.domain.model.AttendanceRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AttendanceRequestRepository extends MongoRepository<AttendanceRequest, String> {

  Optional<AttendanceRequest> findByShopIdAndId(String shopId, String id);

  /** A worker's own requests from {@code fromDate} on, newest day first ({@code shop_employee_date}). */
  List<AttendanceRequest> findByShopIdAndEmployeeIdAndDateGreaterThanEqualOrderByDateDescCreatedAtDesc(
      String shopId, String employeeId, String fromDate);
}
