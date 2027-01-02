package com.inventory.hr.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** One card to print. {@code qrPayload} is the only place the card's secret is sent. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class StaffCardResponse {
  private String employeeId;
  private String code;
  private String name;
  /** null = not given. */
  private String designation;
  private String shopName;
  @ToString.Exclude private String qrPayload;
}
