package com.inventory.product.rest.dto.response;

import com.inventory.product.domain.model.CafePaymentTiming;
import java.time.Instant;
import lombok.Data;

@Data
public class CafeQrSettingsResponse {
  private boolean enabled;
  private CafePaymentTiming paymentTiming = CafePaymentTiming.PAY_LAST;
  private boolean showUpi;
  private String upiId;
  private String upiQrImageUrl;
  private String upiQrPhotoKey;
  private String logoPhotoKey;
  private boolean multipleCustomersPerTable = true;
  private Instant updatedAt;
}
