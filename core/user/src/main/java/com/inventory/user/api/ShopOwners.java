package com.inventory.user.api;

import java.util.Collection;
import java.util.Map;

/**
 * Who owns shops, for the plan module's admin audit pages. The implementation is {@code
 * com.inventory.user.service.api.ShopOwnersImpl}.
 */
public interface ShopOwners {

  /**
   * The active owner of each shop, keyed by shop id, read with one membership query and one users
   * query however many shops are asked for. Shops without an active owner are left out. Empty or
   * null input gives an empty map without reading anything.
   */
  Map<String, ShopOwner> ownersOf(Collection<String> shopIds);

  /** Contact details of a shop owner; never carries credentials. */
  record ShopOwner(String userId, String name, String phone, String email) {}
}
