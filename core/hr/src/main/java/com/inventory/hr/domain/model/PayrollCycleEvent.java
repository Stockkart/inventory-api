package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.PayrollCycleEventKind;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * "This reminder went out" (payroll-cycle P3.4): unique (shopId, period, kind), so a reminder is
 * sent once per shop and cycle even with two backend instances. The insert that wins sends.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_payroll_cycle_events")
public class PayrollCycleEvent {

  @Id private String id;
  private String shopId;
  /** The salary month {@code YYYY-MM}. */
  private String period;
  private PayrollCycleEventKind kind;
  private Instant createdAt;
}
