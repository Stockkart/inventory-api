package com.inventory.user.api.port;

import java.util.Collection;
import java.util.Map;

/**
 * What the user module needs from the shop owner for the admin Users audit page: a shop's name and
 * state, read for a batch of shop ids. The product module owns shops and implements this port in
 * its {@code service/api/} package (module-boundaries B6); without an implementation the page
 * shows no shop names.
 */
public interface ShopDirectoryPort {

  /**
   * The summary of each known shop, keyed by shop id, read once for the whole batch. Unknown ids
   * are absent; null or empty input gives an empty map.
   */
  Map<String, ShopSummary> shops(Collection<String> shopIds);

  /** A shop's name (may be null), stored status (for example APPROVED) and active flag. */
  record ShopSummary(String shopId, String name, String state, boolean active) {}
}
