package com.inventory.plan.service.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.repository.PlanRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerPlanPortImplTest {

  @Mock private PlanRepository planRepository;
  @InjectMocks private BrokerPlanPortImpl port;

  @Test
  void onlyHrPlansAreNamed() {
    List<String> codes = List.of("STARTER", "HR_SALARY");
    when(planRepository.findByCodeIn(codes)).thenReturn(List.of(plan("STARTER", null), plan("HR_SALARY", "hr")));

    assertThat(port.hrPlanCodes(codes)).containsExactly("HR_SALARY");
  }

  private static Plan plan(String code, String verticalId) {
    Plan plan = new Plan();
    plan.setCode(code);
    plan.setVerticalId(verticalId);
    return plan;
  }
}
