package com.inventory.user.api.port;

import java.util.Collection;
import java.util.Map;

/**
 * What the user module needs from HR for the admin Users audit page: the code and designation of
 * the employee each login is linked to, for a batch of shops. HR owns employees and sits above
 * user, so HR implements this port in its {@code service/api/} package (module-boundaries B6);
 * without an implementation the page shows no designations.
 */
public interface HrEmployeeDirectoryPort {

  /**
   * Linked employees of the given shops keyed by (shop, login), read once for the whole batch.
   * Employees linked to no login are left out; null or empty input gives an empty map.
   */
  Map<ShopUserKey, LinkedEmployee> linkedEmployees(Collection<String> shopIds);

  /** A login inside one shop. */
  record ShopUserKey(String shopId, String userId) {}

  /** The employee a login is linked to; designation may be null. */
  record LinkedEmployee(String code, String designation) {}
}
