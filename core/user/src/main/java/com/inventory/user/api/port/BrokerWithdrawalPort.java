package com.inventory.user.api.port;

/** Answered by the plan module, which holds withdrawal requests: lets a bank change wait for an open one. */
public interface BrokerWithdrawalPort {

  boolean hasOpenRequest(String brokerId);
}
