package com.inventory.product.rest.dto.request;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Body of {@code POST /barcodes/delete}, {@code /barcodes/delete-requests} and
 * {@code /barcodes/delete-requests/reject}: the codes to act on, at most 500. Only UNUSED codes
 * are touched.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeleteBarcodesRequest {
  private List<String> codes;
}
