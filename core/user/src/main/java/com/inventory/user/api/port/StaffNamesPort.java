package com.inventory.user.api.port;

import java.util.List;

/**
 * The names of a shop's staff, for screens that only need to say who did something (the captain of a
 * cafe table). HR owns employees and sits beside those modules, so it implements this port in its
 * {@code service/api/} package (module-boundaries B6).
 */
public interface StaffNamesPort {

  /** Active employees' names, sorted, names only; empty when the shop's plan has no HR. */
  List<String> activeNames(String shopId);
}
