package com.inventory.product.rest.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** The Dine In grid: every table with the sessions that hold it, oldest first; none means free. */
/**
 * @param serverTime the server's clock when the board was read: the cards count minutes from it, so
 *     a till with a wrong clock or time zone still shows how long a table has been open
 */
public record CafeTableBoardResponse(boolean multipleCustomers, List<Table> tables, Instant serverTime) {

  /** @param shopQr the shop's table-less QR: its sessions are the guests with no table yet (cafe Shop QR) */
  public record Table(
      String id, String name, boolean active, String color, boolean shopQr, List<Session> sessions) {}

  /**
   * One party. {@code purchaseId} and {@code billStatus} are its open shared bill's, null without one.
   *
   * @param captainName who serves the table; null until picked
   * @param amountDue still to collect: the shared bill, and orders not yet sent, less what is paid
   * @param amountPaid what the guests paid on all their orders, less refunds; rejected orders left out
   * @param amountToReturn prepaid beyond the shared bill, to hand back
   * @param paidOnly held only by paid orders not yet delivered, so the table can be freed by hand
   * @param itemCount items (by quantity) on the shared bill and on orders whose food is not on it
   * @param unsentCount shared bill lines the kitchen has not been sent (or not in this quantity)
   * @param cookingCount phone orders sent to the kitchen and not delivered
   * @param inKitchenCount food still with the kitchen: the bill's counter rounds not marked served,
   *     and {@code cookingCount}'s phone orders (cafe-dine-in-ux F3)
   * @param servedAt the party's last Served press, which "Not served yet" takes back; null when none
   * @param phoneOrderCount orders the party placed from a phone (QR), rejected ones left out (F2)
   * @param paidNotServed the shared bill is paid and food is still out, so the party keeps the table
   *     until Served or Free table (cafe-dine-in-ux G1, G2)
   * @param lastPaymentMode how the party's last payment was made (the paid bill's method, else the
   *     last payment on a phone order: CASH, UPI, ONLINE, CARD, CREDIT…); null when nothing is paid (G5)
   * @param lastPaymentAt when that payment was recorded; null when unknown
   * @param lastPaymentAmount that payment's amount
   * @param paidClaimedAt when a guest said they paid, on an order waiting for the cashier to check it
   * @param tokenNo a Shop QR guest's token (cafe Shop QR); null at a table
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
      boolean paidOnly,
      int itemCount,
      int unsentCount,
      int cookingCount,
      int inKitchenCount,
      Instant servedAt,
      int phoneOrderCount,
      boolean paidNotServed,
      String lastPaymentMode,
      Instant lastPaymentAt,
      BigDecimal lastPaymentAmount,
      Instant paidClaimedAt,
      String tokenNo) {}
}
