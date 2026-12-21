package com.inventory.product.domain.model.enums;

/**
 * Where a Barcodes page row comes from: a {@code barcode_pool} row (generated here, or attached
 * with the Attach button) or a barcode saved only on a product, such as a manufacturer code.
 */
public enum BarcodeSource {
  GENERATED,
  EXISTING
}
