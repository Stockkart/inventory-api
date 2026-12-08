package com.inventory.user.api;

import com.inventory.user.domain.model.BrokerStatus;

/** Broker sessions ({@code /api/v1/broker/**}), for the request pipeline. */
public interface BrokerSessions {

  /** Request attribute holding the signed-in broker's id. */
  String BROKER_ID_ATTRIBUTE = "brokerId";

  /**
   * Resolves a bearer token to a broker's live session. Any status may sign in; callers decide
   * what each status may do.
   *
   * @throws com.inventory.common.exception.AuthenticationException when the token is unknown or expired
   */
  BrokerPrincipal authenticate(String token);

  /** The broker behind a request. */
  record BrokerPrincipal(String brokerId, BrokerStatus status) {}
}
