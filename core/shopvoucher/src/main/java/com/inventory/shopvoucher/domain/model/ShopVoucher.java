package com.inventory.shopvoucher.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A voucher a shop made. The id is {@code shopId:CODE}, so a code is unique in its shop. */
@Data
@NoArgsConstructor
@Document(collection = ShopVoucher.COLLECTION)
public class ShopVoucher {

  public static final String COLLECTION = "shop_vouchers";

  @Id
  private String id;
  private String shopId;
  private String code;
  /** True: {@code value} is a percentage. False: rupees. */
  private boolean percent;
  private BigDecimal value;
  private BigDecimal maxDiscount;
  private BigDecimal minimumBill;
  /** First and last day it works, in India; null is open-ended. */
  private LocalDate startsOn;
  private LocalDate endsOn;
  /** Null: any number of bills. */
  private Integer usesLeft;
  private int usedCount;
  /** Null: no limit per customer. */
  private Integer usesPerCustomer;
  private boolean active;
  private boolean showToCustomers;
  private String offerText;
  private String createdBy;
  private Instant createdAt;
}
