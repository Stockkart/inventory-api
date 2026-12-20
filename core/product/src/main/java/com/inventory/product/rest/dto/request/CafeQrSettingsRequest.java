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
}
