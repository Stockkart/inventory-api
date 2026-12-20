package com.inventory.product.rest.dto.response;

import lombok.Data;

/** An open guest session at a table: the targets of "move order" and "merge". */
@Data
public class CafeQrGroupResponse {
  private String id;
  private String tableId;
  private String tableName;
  private String customerName;
  private String customerPhone;
  private String purchaseId;
}
