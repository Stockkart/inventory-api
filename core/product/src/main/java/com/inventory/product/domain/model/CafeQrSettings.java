package com.inventory.product.domain.model;

import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A cafe's QR ordering choices. One document per shop; its id is the shop id. */
@Data
@Document(collection = "cafe_qr_settings")
public class CafeQrSettings {
  /** The shop id. */
  @Id private String id;
  private boolean enabled;
  private CafePaymentTiming paymentTiming = CafePaymentTiming.PAY_LAST;
  /** Whether the guest's phone shows the shop's UPI details to pay from. */
  private boolean showUpi;
  private String upiId;
  private String upiQrImageUrl;
  /** The scanner picture uploaded like a menu photo (its storage key); wins over the link. */
  private String upiQrPhotoKey;
  /** The shop's logo on the guest menu, uploaded like a menu photo (cafe menu logo); null for none. */
  private String logoPhotoKey;
  /** Null (never chosen) means yes, as before the setting existed. */
  private Boolean multipleCustomersPerTable;
  private Instant updatedAt;
  private String updatedBy;

  public boolean allowsMultipleCustomers() {
    return !Boolean.FALSE.equals(multipleCustomersPerTable);
  }
}
