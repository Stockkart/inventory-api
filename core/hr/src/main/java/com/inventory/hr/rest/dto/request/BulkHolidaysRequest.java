package com.inventory.hr.rest.dto.request;

import java.util.List;
import lombok.Data;

/** {@code POST /hr/holidays/bulk}: the New rows of an import preview (hr-improvements R1.5). */
@Data
public class BulkHolidaysRequest {
  private List<SaveHolidayRequest> holidays;
}
