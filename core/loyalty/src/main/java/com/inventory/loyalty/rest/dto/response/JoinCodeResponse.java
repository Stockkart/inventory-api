package com.inventory.loyalty.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class JoinCodeResponse {
  private int expiresInSeconds;
  private int resendAfterSeconds;
}
