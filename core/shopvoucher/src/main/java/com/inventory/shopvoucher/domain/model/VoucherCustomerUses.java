package com.inventory.shopvoucher.domain.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * How often one phone has used one voucher; the id is {@code voucherId:phone}. One document per
 * pair, so the limit is checked and counted in a single write.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = VoucherCustomerUses.COLLECTION)
public class VoucherCustomerUses {

  public static final String COLLECTION = "voucher_customer_uses";

  @Id
  private String id;
  private int used;
}
