package com.inventory.user.rest.dto.response;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class BrokerLoginResponse {

  private String token;
  private Instant expiresAt;
  private BrokerResponse broker;
}
