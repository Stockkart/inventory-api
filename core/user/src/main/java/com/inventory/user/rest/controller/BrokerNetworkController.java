package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.rest.dto.request.BrokerInviteRequest;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.rest.dto.response.BrokerTreeNode;
import com.inventory.user.service.BrokerAuthService;
import com.inventory.user.service.BrokerInviteService;
import com.inventory.user.service.BrokerTreeService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A broker's own network: inviting children and reading its subtree. */
@RestController
@RequestMapping("/api/v1/broker")
@Latency(module = "user")
@RecordRequestRate(module = "user")
@RecordStatusCodes(module = "user")
public class BrokerNetworkController {

  @Autowired
  private BrokerAuthService brokerAuthService;

  @Autowired
  private BrokerInviteService brokerInviteService;

  @Autowired
  private BrokerTreeService brokerTreeService;

  /** The broker's own subtree: id, name, status and counts only. */
  @GetMapping("/network")
  public ResponseEntity<ApiResponse<List<BrokerTreeNode>>> network(HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(brokerTreeService.subtreeOf(
        BrokerAuthController.auth(brokerAuthService, httpRequest).brokerId())));
  }

  @PostMapping("/invites")
  public ResponseEntity<ApiResponse<BrokerResponse>> invite(
      @RequestBody BrokerInviteRequest request, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(
        brokerInviteService.inviteChild(BrokerAuthController.auth(brokerAuthService, httpRequest), request)));
  }

  @GetMapping("/invites")
  public ResponseEntity<ApiResponse<List<BrokerResponse>>> invites(HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(
        brokerInviteService.listInvites(BrokerAuthController.auth(brokerAuthService, httpRequest))));
  }

  @PostMapping("/invites/{id}/resend")
  public ResponseEntity<ApiResponse<BrokerResponse>> resend(
      @PathVariable String id, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(
        brokerInviteService.resendAsBroker(BrokerAuthController.auth(brokerAuthService, httpRequest), id)));
  }
}
