package com.inventory.user.rest.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A reason for an admin action (suspend, reinstate, reject). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BrokerReasonRequest {

  private String reason;
}
