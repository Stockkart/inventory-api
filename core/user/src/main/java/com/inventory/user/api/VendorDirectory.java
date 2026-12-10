package com.inventory.user.api;

import java.util.Collection;
import java.util.Map;

/**
 * Vendor names for other modules, which never read the {@code vendors} collection themselves. The
 * implementation is {@code com.inventory.user.service.api.VendorDirectoryImpl}.
 */
public interface VendorDirectory {

  /**
   * The name of each vendor, keyed by vendor id, in one read however many are asked for. Vendors
   * that do not exist or have no name are left out. Empty or null input gives an empty map without
   * reading anything.
   */
  Map<String, String> namesOf(Collection<String> vendorIds);
}
