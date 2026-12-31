package com.inventory.plan.domain.model;

import java.time.Instant;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** The one broker a shop is linked to, written with its first paid broker-voucher sale. Unique per shop. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "broker_shop_links")
public class BrokerShopLink {

  @Id
  private String id;
  private String shopId;
  /** The selling broker, or the one an HR plan voucher's cut was paid to. */
  private String brokerId;
  private String orderId;
  private String voucherCode;
  private boolean selfSale;
  private Map<String, Object> snapshot;
  private Instant createdAt;
}
