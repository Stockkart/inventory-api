package com.inventory.user.rest.dto.response;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A one-time password reset link an admin hands to a broker. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BrokerResetLinkResponse {

  private String link;
  private Instant expiresAt;
}
