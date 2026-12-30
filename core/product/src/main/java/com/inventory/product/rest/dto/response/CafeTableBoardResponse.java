package com.inventory.product.rest.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** The Dine In grid: every table with the sessions that hold it, oldest first; none means free. */
public record CafeTableBoardResponse(boolean multipleCustomers, List<Table> tables) {

  public record Table(String id, String name, boolean active, String color, List<Session> sessions) {}

  /**
   * One party. {@code purchaseId} and {@code billStatus} are its open shared bill's, null without one.
   *
   * @param captainName who serves the table; null until picked
   * @param amountDue still to collect: the shared bill, and orders not yet sent, less what is paid
   * @param amountPaid what the guests paid on all their orders, less refunds; rejected orders left out
   * @param amountToReturn prepaid beyond the shared bill, to hand back
   * @param paidOnly held only by paid food not yet delivered, so the table can be freed by hand
   */
  public record Session(
      String groupId,
      String purchaseId,
      String billStatus,
      String customerName,
      String captainName,
      Instant openedAt,
      BigDecimal amountDue,
      BigDecimal amountPaid,
      BigDecimal amountToReturn,
      int waitingCount,
      int stalledCount,
      boolean paidOnly) {}
}
