package com.inventory.user.rest.dto.response;

import java.math.BigDecimal;
import java.util.List;

/** What a move would cut: every sell right of the broker and its branch that is wider than the new parent allows. */
public record BrokerMovePreviewResponse(int brokersMoved, List<NarrowedRight> narrowedRights) {

  /** {@code newMax} is null and {@code removed} true when the plan drops out entirely. */
  public record NarrowedRight(String brokerId, String planCode, BigDecimal oldMax, BigDecimal newMax, boolean removed) {}
}
