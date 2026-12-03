package com.inventory.hr.rest.dto.request;

import lombok.Data;
import lombok.ToString;

/** {@code POST /hr/worker/pay-queries} (team-app-pay A6.2). */
@Data
public class PayQueryRequest {
  /** YYYY-MM of the month under review. */
  private String period;
  /** yyyy-MM-dd inside that month; null = about the month as a whole. */
  private String date;
  /** 1–300 characters. Left out of toString (it is the worker's own words). */
  @ToString.Exclude private String note;
}
