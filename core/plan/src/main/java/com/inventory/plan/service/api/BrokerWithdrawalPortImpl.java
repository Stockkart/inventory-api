package com.inventory.plan.service.api;

import com.inventory.plan.domain.model.BrokerWithdrawalStatus;
import com.inventory.plan.domain.repository.BrokerWithdrawalRepository;
import com.inventory.user.api.port.BrokerWithdrawalPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BrokerWithdrawalPortImpl implements BrokerWithdrawalPort {

  @Autowired
  private BrokerWithdrawalRepository withdrawals;

  @Override
  public boolean hasOpenRequest(String brokerId) {
    return withdrawals.existsByBrokerIdAndStatus(brokerId, BrokerWithdrawalStatus.OPEN);
  }
}
