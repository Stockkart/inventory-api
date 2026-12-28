package com.inventory.hr.rest.dto.request;

import com.inventory.hr.domain.model.enums.LeaveJoinRule;
import java.math.BigDecimal;
import lombok.Data;

@Data
public class SaveLeaveTypeRequest {
  private String name;
  private Boolean paid;
  /** Days per leave year; null = no limit. */
  private BigDecimal yearlyQuotaDays;
  /** Rule for people who join mid-year; null = MONTHLY on create, unchanged on update. */
  private LeaveJoinRule joinRule;
  /**
   * Most working days in a row, 1–90; null = no limit. A full value like the quota: an update
   * without it clears the limit.
   */
  private Integer maxConsecutiveDays;
  /** null = active on create, unchanged on update. */
  private Boolean active;
}
