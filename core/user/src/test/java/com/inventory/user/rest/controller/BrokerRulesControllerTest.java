package com.inventory.user.rest.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.user.api.AdminSessions;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.rest.dto.response.BrokerRulesResponse;
import com.inventory.user.service.Actor;
import com.inventory.user.service.BrokerAuthService;
import com.inventory.user.service.BrokerAuthentication;
import com.inventory.user.service.BrokerRulesService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

@ExtendWith(MockitoExtension.class)
class BrokerRulesControllerTest {

  @Mock private BrokerAuthService brokerAuthService;
  @Mock private BrokerRulesService brokerRulesService;
  @InjectMocks private BrokerRulesController controller;
  @InjectMocks private BrokerAdminRulesController adminController;

  private static final CommissionRule CUT = new CommissionRule(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE);

  @Test
  void brokerCallsActAsTheSignedInBrokerNeverAsAnIdFromTheBody() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("Authorization", "Bearer tok");
    when(brokerAuthService.authenticate("tok")).thenReturn(
        new BrokerAuthentication(BrokerUser.builder().id("parent").build(), null));
    BrokerRulesResponse view = new BrokerRulesResponse("child", null, CUT, List.of(), List.of(), null);
    when(brokerRulesService.viewForParent("parent", "child")).thenReturn(view);

    ResponseEntity<ApiResponse<BrokerRulesResponse>> response = controller.setCommissionRule("child", CUT, request);

    verify(brokerRulesService).setCommissionRule(Actor.broker("parent"), "child", CUT);
    assertThat(response.getBody().getData()).isSameAs(view);
  }

  @Test
  void adminCallsActAsTheAdminFromTheSession() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute(AdminSessions.ADMIN_ID_ATTRIBUTE, "a1");

    adminController.setCommissionRule("child", CUT, request);

    verify(brokerRulesService).setCommissionRule(eq(Actor.admin("a1")), eq("child"), any());
  }
}
