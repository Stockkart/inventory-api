package com.inventory.plan.service.api;

import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.utils.PlanScope;
import com.inventory.user.api.port.BrokerPlanPort;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BrokerPlanPortImpl implements BrokerPlanPort {

  @Autowired
  private PlanRepository planRepository;

  @Override
  public Set<String> hrPlanCodes(Collection<String> planCodes) {
    return planRepository.findByCodeIn(planCodes).stream()
        .filter(plan -> PlanScope.isHr(plan.getVerticalId())).map(Plan::getCode).collect(Collectors.toSet());
  }
}
