package com.inventory.hr.rest.dto.request;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** {@code POST /attendance/cards}: whose cards to print. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class StaffCardsRequest {
  /** 1–100 employee ids of this shop. */
  private List<String> employeeIds;
}
