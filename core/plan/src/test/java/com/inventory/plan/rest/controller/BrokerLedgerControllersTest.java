package com.inventory.plan.rest.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import com.inventory.plan.service.broker.BrokerLedgerQueryService;
import com.inventory.plan.service.broker.BrokerReviewService;
import com.inventory.user.api.AdminSessions;
import com.inventory.user.api.BrokerSessions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.RequestMapping;

@ExtendWith(MockitoExtension.class)
class BrokerLedgerControllersTest {

  @Mock private BrokerLedgerQueryService queryService;
  @Mock private BrokerReviewService reviewService;
  @InjectMocks private BrokerEarningsController earnings;
  @InjectMocks private BrokerAdminLedgerController admin;

  @Test
  void earningsAreAlwaysThoseOfTheSignedInBroker() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute(BrokerSessions.BROKER_ID_ATTRIBUTE, "b1");

    earnings.earnings(0, 20, request);
    earnings.balance(request);

    verify(queryService).earnings("b1", 0, 20);
    verify(queryService).balance("b1");
  }

  @Test
  void reviewDecisionsActAsTheAdminFromTheSession() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute(AdminSessions.ADMIN_ID_ATTRIBUTE, "a1");

    admin.approve("o1", null, request);

    verify(reviewService).approve("a1", "o1", null);
  }

  @Test
  void brokerPathsAndAdminPathsStayOnTheirOwnInterceptors() {
    assertThat(BrokerEarningsController.class.getAnnotation(RequestMapping.class).value()[0])
        .isEqualTo("/api/v1/broker");
    assertThat(BrokerAdminLedgerController.class.getAnnotation(RequestMapping.class).value()[0])
        .startsWith("/api/v1/admin");
  }
}
