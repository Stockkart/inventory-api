package com.inventory.user.service;

import com.inventory.user.domain.model.BrokerSession;
import com.inventory.user.domain.model.BrokerUser;

/** The broker behind a request and the session they used. */
public record BrokerAuthentication(BrokerUser broker, BrokerSession session) {

  public String brokerId() {
    return broker.getId();
  }
}
