package com.inventory.loyalty.api;

import java.math.BigDecimal;

/** What billing and returns ask of loyalty. */
public interface LoyaltyPoints {

  enum Status {
    MATCHED,
    EMAIL_MISMATCH,
    NOT_MEMBER,
    OFF
  }

  /** {@code memberId} only when matched. */
  record Match(Status status, String memberId) {}

  /** Whether this phone and email are one member of the shop. Wrong emails are counted. */
  Match match(String shopId, String phone, String email);

  /** @return the points this bill earned, 0 when it earns none; the same bill counts once */
  int earn(String shopId, String memberId, String purchaseId, BigDecimal goodsAmount, String userId);

  int balance(String shopId, String memberId);

  /**
   * Uses points on a bill, oldest expiry first; the same bill spends once. Refused when the balance
   * is short.
   */
  void spend(String shopId, String memberId, String purchaseId, int points, BigDecimal goodsAmount,
      String userId);

  /** Gives back the used points in proportion to what has now been returned, with their own expiry. */
  void giveBack(String shopId, String purchaseId, String refundId, BigDecimal returnedAmount,
      boolean fullyReturned, String userId);

  /** Takes back the bill's points in proportion to what has now been returned. */
  void takeBack(String shopId, String purchaseId, String refundId, BigDecimal returnedAmount,
      boolean fullyReturned, String userId);
}
