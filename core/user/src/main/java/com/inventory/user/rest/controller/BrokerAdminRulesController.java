package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.api.AdminSessions;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.rest.dto.request.BrokerSellRightsRequest;
import com.inventory.user.rest.dto.response.BrokerRuleChangeResponse;
import com.inventory.user.rest.dto.response.BrokerRulesResponse;
import com.inventory.user.service.Actor;
import com.inventory.user.service.BrokerRulesService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin view and edit of any broker's rules. Runs behind AdminAuthenticationInterceptor. */
@RestController
@RequestMapping("/api/v1/admin/brokers/{id}")
@Latency(module = "user")
@RecordRequestRate(module = "user")
@RecordStatusCodes(module = "user")
public class BrokerAdminRulesController {

  @Autowired
  private BrokerRulesService brokerRulesService;

  @GetMapping("/rules")
  public ResponseEntity<ApiResponse<BrokerRulesResponse>> rules(@PathVariable String id) {
    return ok(brokerRulesService.view(id));
  }

  @PutMapping("/pool-rule")
  public ResponseEntity<ApiResponse<BrokerRulesResponse>> setPoolRule(
      @PathVariable String id, @RequestBody PoolRule rule, HttpServletRequest http) {
    brokerRulesService.setPoolRule(admin(http), id, rule);
    return ok(brokerRulesService.view(id));
  }

  @PutMapping("/commission-rule")
  public ResponseEntity<ApiResponse<BrokerRulesResponse>> setCommissionRule(
      @PathVariable String id, @RequestBody CommissionRule rule, HttpServletRequest http) {
    brokerRulesService.setCommissionRule(admin(http), id, rule);
    return ok(brokerRulesService.view(id));
  }

  @PutMapping("/sell-rights")
  public ResponseEntity<ApiResponse<BrokerRulesResponse>> setSellRights(
      @PathVariable String id, @RequestBody BrokerSellRightsRequest request, HttpServletRequest http) {
    brokerRulesService.setSellRights(admin(http), id, request == null ? null : request.getSellRights());
    return ok(brokerRulesService.view(id));
  }

  @GetMapping("/rule-changes")
  public ResponseEntity<ApiResponse<List<BrokerRuleChangeResponse>>> changes(@PathVariable String id) {
    return ok(brokerRulesService.changes(id));
  }

  private static Actor admin(HttpServletRequest request) {
    return Actor.admin((String) request.getAttribute(AdminSessions.ADMIN_ID_ATTRIBUTE));
  }

  private static <T> ResponseEntity<ApiResponse<T>> ok(T body) {
    return ResponseEntity.ok(ApiResponse.success(body));
  }
}
