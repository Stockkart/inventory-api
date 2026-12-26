package com.inventory.loyalty.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One shop's loyalty switch. A shop without a record has loyalty off. */
@Data
@NoArgsConstructor
@Document(collection = "loyalty_settings")
public class LoyaltySettings {

  @Id
  private String shopId;
  private boolean enabled;
  /** {@code earnPoints} for every {@code earnPerAmount} rupees; null earns nothing. */
  private Integer earnPoints;
  private BigDecimal earnPerAmount;
  private BigDecimal earnMinimumBill;
  /** Days until points expire; null or 0 never. */
  private Integer pointsExpiryDays;
  /** Bills a member may earn on in one day; null means 3. */
  private Integer maxEarningBillsPerDay;
  private String updatedBy;
  private Instant updatedAt;
}
