package com.inventory.product.utils.constants;

/**
 * Metric names for Prometheus/Grafana. Use with MetricsWrapper.record().
 */
public final class ProductMetricsConstants {

  private ProductMetricsConstants() {}

  public static final String MODULE = "product";

  // Orders / Checkout
  public static final String ORDERS_COMPLETED = "inventory_product_orders_completed_total";
  public static final String ORDERS_AMOUNT = "inventory_product_orders_amount";
  /** Completed sales that carried a delivery / other charge; tag kind=delivery|other. */
  public static final String SALE_CHARGES = "inventory_product_sale_charges_total";
  public static final String CART_CREATED = "inventory_product_cart_created_total";
  public static final String CART_UPDATED = "inventory_product_cart_updated_total";

  // Inventory
  public static final String INVENTORY_OPERATION = "inventory_product_inventory_operations_total";
  public static final String INVENTORY_ITEMS_ADDED = "inventory_product_inventory_items_added";

  // Refunds
  public static final String REFUNDS_TOTAL = "inventory_product_refunds_total";
  public static final String REFUND_AMOUNT = "inventory_product_refund_amount";

  // Invoices
  public static final String INVOICES_GENERATED = "inventory_product_invoices_generated_total";
  public static final String INVENTORY_CORRECTIONS = "inventory_product_inventory_corrections_total";
  public static final String VENDOR_PURCHASES = "inventory_product_vendor_purchases_total";
  public static final String VENDOR_RETURNS = "inventory_product_vendor_returns_total";
  public static final String QUOTATIONS_TOTAL = "inventory_product_quotations_total";
  public static final String CREDIT_NOTES_TOTAL = "inventory_product_credit_notes_total";
  public static final String BARCODES_GENERATED = "inventory_product_barcodes_generated_total";
  public static final String QR_TOKENS_TOTAL = "inventory_product_qr_tokens_total";
  /** Phone barcode scanner for Scan & Sell, tagged operation = create | pair | claim | scan | end. */
  public static final String PHONE_SCANNER_TOTAL = "inventory_product_phone_scanner_total";

  // Printing (dot matrix, through the print bridge). Tagged operation = document source and
  // outcome = what happened, the two tags the module dashboard breaks a business panel down by.
  public static final String PRINT_JOBS = "inventory_product_print_jobs_total";
  public static final String PRINT_JOB_OUTCOMES = "inventory_product_print_job_outcomes_total";
  public static final String PRINT_BRIDGE_CHECKS = "inventory_product_print_bridge_checks_total";

  // Invoice images (logo, signature, watermark) read from the shop asset store for a print.
  // Counted only when the store is asked (not when the image is already in memory). Tagged
  // outcome = loaded | missing | failed.
  public static final String BRANDING_IMAGE_LOADS = "inventory_product_branding_image_loads_total";

  // Rate rules settings
  public static final String RATE_RULES_UPDATES = "inventory_product_rate_rules_updates_total";
}
