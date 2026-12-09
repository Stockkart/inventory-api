package com.inventory.user.service.api;

import com.inventory.user.api.BrokerSessions;
import com.inventory.user.service.BrokerAuthService;
import com.inventory.user.service.BrokerAuthentication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BrokerSessionsImpl implements BrokerSessions {

  @Autowired
  private BrokerAuthService brokerAuthService;

  @Override
  public BrokerPrincipal authenticate(String token) {
    BrokerAuthentication auth = brokerAuthService.authenticate(token);
    return new BrokerPrincipal(auth.brokerId(), auth.broker().getStatus());
  }
}
