package com.inventory.user.service.api;

import com.inventory.user.api.BrokerRulesApi;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.api.SellRight;
import com.inventory.user.domain.model.BrokerRules;
import com.inventory.user.domain.repository.BrokerRulesRepository;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.service.BrokerRightsResolver;
import com.inventory.user.validation.BrokerRulesValidator;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BrokerRulesApiImpl implements BrokerRulesApi {

  @Autowired
  private BrokerUserRepository brokerUserRepository;
  @Autowired
  private BrokerRulesRepository rulesRepository;
  @Autowired
  private BrokerRightsResolver rightsResolver;
  @Autowired
  private BrokerRulesValidator rulesValidator;

  @Override
  public List<SellRight> effectiveSellRights(String brokerId) {
    return brokerUserRepository.findById(brokerId).map(rightsResolver::effective).orElse(List.of());
  }

  @Override
  public Optional<PoolRule> poolRuleOf(String topBrokerId) {
    return rulesRepository.findByBrokerId(topBrokerId).map(BrokerRules::getPoolRule);
  }

  @Override
  public Optional<CommissionRule> commissionRuleOf(String brokerId) {
    return rulesRepository.findByBrokerId(brokerId).map(BrokerRules::getCommissionRule);
  }

  @Override
  public PoolRule validatedPool(PoolRule rule) {
    return rulesValidator.pool(rule);
  }
}
