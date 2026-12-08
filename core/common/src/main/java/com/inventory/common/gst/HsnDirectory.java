package com.inventory.common.gst;

/**
 * Which HSN and SAC codes the GST network accepts. The implementation (in the taxation module)
 * reads the official GSTN HSN/SAC list shipped with the application. A code can have the right
 * shape and still not be a tariff line, and the portal rejects a GSTR-1 that files under one, so
 * a product is checked against the list when it is saved, not when the return is filed.
 *
 * <p>Declared here so modules that cannot depend on taxation (products) can still ask.
 */
public interface HsnDirectory {

  /**
   * Whether {@code code}, exactly as given, is an entry of the list: 4, 6 or 8 digits and nothing
   * else. A code that is not listed is unknown even when its parent heading is, because the
   * portal checks the code it is sent, not its heading.
   */
  boolean isKnown(String code);
}
