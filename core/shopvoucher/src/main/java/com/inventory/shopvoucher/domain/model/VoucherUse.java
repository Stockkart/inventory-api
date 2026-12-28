package com.inventory.shopvoucher.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A voucher used on a placed order. The id is the order's, so an order counts once. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "voucher_uses")
public class VoucherUse {

  @Id
  private String purchaseId;
  private String shopId;
  private String voucherId;
  private String phone;
  private Instant usedAt;
}
