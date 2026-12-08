package com.inventory.analytics.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Count of buyers in a segment: REPEAT, ONE_TIME, or WALK_IN (bills with no customer). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProductBuyerSplitDto {
  private String segment;
  private Integer count;
}
