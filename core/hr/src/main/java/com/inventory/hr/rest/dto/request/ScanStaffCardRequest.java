package com.inventory.hr.rest.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** {@code POST /attendance/cards/scan}: the text of the scanned QR, as read. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ScanStaffCardRequest {
  @ToString.Exclude private String card;
}
