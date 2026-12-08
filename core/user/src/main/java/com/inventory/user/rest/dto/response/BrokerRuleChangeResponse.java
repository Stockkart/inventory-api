package com.inventory.user.rest.dto.response;

import com.inventory.user.domain.model.BrokerRuleChange;
import java.time.Instant;

public record BrokerRuleChangeResponse(String id, String actorType, String actorId, String field,
    String oldValueJson, String newValueJson, Instant at) {

  public static BrokerRuleChangeResponse of(BrokerRuleChange c) {
    return new BrokerRuleChangeResponse(c.getId(), c.getActorType(), c.getActorId(), c.getField(),
        c.getOldValueJson(), c.getNewValueJson(), c.getAt());
  }
}
