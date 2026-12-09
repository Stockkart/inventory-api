package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.rest.dto.request.BrokerSellRightsRequest;
import com.inventory.user.rest.dto.response.BrokerNoticeResponse;
import com.inventory.user.rest.dto.response.BrokerRulesResponse;
import com.inventory.user.service.Actor;
import com.inventory.user.service.BrokerAuthService;
import com.inventory.user.service.BrokerRulesService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A broker's own rules and notices, and the rules it sets on its direct children. */
@RestController
@RequestMapping("/api/v1/broker")
@Latency(module = "user")
@RecordRequestRate(module = "user")
@RecordStatusCodes(module = "user")
public class BrokerRulesController {

  @Autowired
  private BrokerAuthService brokerAuthService;

  @Autowired
  private BrokerRulesService brokerRulesService;

  @GetMapping("/me/rules")
  public ResponseEntity<ApiResponse<BrokerRulesResponse>> myRules(HttpServletRequest http) {
    return ok(brokerRulesService.viewOwn(callerId(http)));
  }

  @GetMapping("/network/{childId}/rules")
  public ResponseEntity<ApiResponse<BrokerRulesResponse>> childRules(
      @PathVariable String childId, HttpServletRequest http) {
    return ok(brokerRulesService.viewForParent(callerId(http), childId));
  }

  @PutMapping("/network/{childId}/commission-rule")
  public ResponseEntity<ApiResponse<BrokerRulesResponse>> setCommissionRule(
      @PathVariable String childId, @RequestBody CommissionRule rule, HttpServletRequest http) {
    String caller = callerId(http);
    brokerRulesService.setCommissionRule(Actor.broker(caller), childId, rule);
    return ok(brokerRulesService.viewForParent(caller, childId));
  }

  @PutMapping("/network/{childId}/sell-rights")
  public ResponseEntity<ApiResponse<BrokerRulesResponse>> setSellRights(
      @PathVariable String childId, @RequestBody BrokerSellRightsRequest request, HttpServletRequest http) {
    String caller = callerId(http);
    brokerRulesService.setSellRights(Actor.broker(caller), childId, request == null ? null : request.getSellRights());
    return ok(brokerRulesService.viewForParent(caller, childId));
  }

  @GetMapping("/notices")
  public ResponseEntity<ApiResponse<List<BrokerNoticeResponse>>> notices(HttpServletRequest http) {
    return ok(brokerRulesService.notices(callerId(http)));
  }

  @PostMapping("/notices/{id}/read")
  public ResponseEntity<ApiResponse<Void>> markRead(@PathVariable String id, HttpServletRequest http) {
    brokerRulesService.markNoticeRead(callerId(http), id);
    return ok(null);
  }

  private String callerId(HttpServletRequest http) {
    return BrokerAuthController.auth(brokerAuthService, http).brokerId();
  }

  private static <T> ResponseEntity<ApiResponse<T>> ok(T body) {
    return ResponseEntity.ok(ApiResponse.success(body));
  }
}
