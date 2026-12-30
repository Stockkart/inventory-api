package com.inventory.common.event;

/**
 * Tells a shop's open web tabs that something changed, so they re-fetch it through their own
 * permission-checked API. A signal carries a name only, never data: the live stream is per shop
 * and its listeners have different permissions, so content must not travel on it.
 *
 * <p>Implemented by {@code reminders} (the owner of {@code /api/v1/events/stream}); other modules
 * depend on this interface only, so {@code hr} does not depend on {@code reminders}. Delivery is
 * best effort: a tab that misses a signal catches up on its next poll.
 */
public interface ShopSignals {

  /** A new HR notification row for the shop (the bell re-fetches its own rows). */
  String HR_NOTIFICATIONS_CHANGED = "HR_NOTIFICATIONS_CHANGED";

  /** A phone scanner connected to, or sent a scan for, one of the shop's Scan & Sell screens. */
  String PHONE_SCANNER = "PHONE_SCANNER";

  /** Sends {@code name} to every open stream of {@code shopId}; never throws. */
  void signal(String shopId, String name);
}
