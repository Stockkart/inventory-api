package com.inventory.product.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Result of the owner's permanent delete: {@code deleted} codes are gone; {@code skipped} is how
 * many asked-for codes were not (attached meanwhile, already gone, or never in the pool).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeleteBarcodesResponse {
  private int deleted;
  private int skipped;
}
