package com.inventory.product.rest.dto.request;

import com.inventory.product.domain.model.CafePaymentTiming;
import lombok.Data;

@Data
public class CafeQrSettingsRequest {
  private boolean enabled;
  private CafePaymentTiming paymentTiming;
  private boolean showUpi;
  private String upiId;
  private String upiQrImageUrl;
  /** An uploaded scanner picture, as the menu photo upload returned it; blank removes it. */
  private String upiQrPhotoKey;
  /** The guest menu's shop logo (a menu photo key); left out keeps it, empty removes it. */
  private String logoPhotoKey;
  /** Null keeps the stored choice: an older app does not send it. */
  private Boolean multipleCustomersPerTable;
}
