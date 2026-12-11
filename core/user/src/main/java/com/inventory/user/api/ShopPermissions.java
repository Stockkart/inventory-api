package com.inventory.user.api;

/** What a user may do in a shop, for other modules. */
public interface ShopPermissions {

  /** True when the user has access to the shop (a member, or a legacy user of that shop). */
  boolean hasAccess(String shopId, String userId);

  /** True when the user may edit the shop's rate rules and override or reset generated rates. */
  boolean canEditRates(String shopId, String userId);

  /** True when the user owns the shop (an OWNER membership, or the legacy shop owner). */
  boolean hasOwnerAccess(String shopId, String userId);

  /**
   * True when the user is the shop's owner, an admin or a manager: the rule that also decides who
   * may approve stock corrections. False for every other member and for a user with no access to
   * the shop.
   */
  boolean hasManagerAccess(String shopId, String userId);
}
