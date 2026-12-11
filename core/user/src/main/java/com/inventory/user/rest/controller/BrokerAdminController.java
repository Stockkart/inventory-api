package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.api.AdminSessions;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.rest.dto.request.BrokerInviteRequest;
import com.inventory.user.rest.dto.request.BrokerMoveRequest;
import com.inventory.user.rest.dto.response.BrokerMovePreviewResponse;
import com.inventory.user.service.BrokerMoveService;
import com.inventory.user.rest.dto.request.BrokerReasonRequest;
import com.inventory.user.rest.dto.request.BrokerRejectRequest;
import com.inventory.user.rest.dto.request.BrokerWithdrawalsBlockedRequest;
import com.inventory.user.rest.dto.response.BrokerKycRevealResponse;
import com.inventory.user.rest.dto.response.BrokerResetLinkResponse;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.rest.dto.response.BrokerTreeNode;
import com.inventory.user.service.BrokerAdminService;
import com.inventory.user.service.BrokerInviteService;
import com.inventory.user.service.BrokerTreeService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin management of brokers. Runs behind AdminAuthenticationInterceptor. */
@RestController
@RequestMapping("/api/v1/admin/brokers")
@Latency(module = "user")
@RecordRequestRate(module = "user")
@RecordStatusCodes(module = "user")
public class BrokerAdminController {

  @Autowired
  private BrokerAdminService brokerAdminService;

  @Autowired
  private BrokerInviteService brokerInviteService;

  @Autowired
  private BrokerTreeService brokerTreeService;

  @Autowired
  private BrokerMoveService brokerMoveService;

  @PostMapping("/invite")
  public ResponseEntity<ApiResponse<BrokerResponse>> invite(
      @RequestBody BrokerInviteRequest request, HttpServletRequest http) {
    return ok(brokerInviteService.inviteTopLevel(adminId(http), request));
  }

  @PostMapping("/{id}/resend-invite")
  public ResponseEntity<ApiResponse<BrokerResponse>> resendInvite(@PathVariable String id, HttpServletRequest http) {
    return ok(brokerInviteService.resendAsAdmin(id, adminId(http)));
  }

  @PostMapping("/{id}/reset-link")
  public ResponseEntity<ApiResponse<BrokerResetLinkResponse>> resetLink(@PathVariable String id, HttpServletRequest http) {
    return ok(brokerInviteService.adminResetLink(id, adminId(http)));
  }

  @GetMapping
  public ResponseEntity<ApiResponse<List<BrokerResponse>>> list(@RequestParam(required = false) BrokerStatus status) {
    return ok(brokerAdminService.list(status));
  }

  @GetMapping("/tree")
  public ResponseEntity<ApiResponse<List<BrokerTreeNode>>> tree() {
    return ok(brokerTreeService.forest());
  }

  @GetMapping("/{id}")
  public ResponseEntity<ApiResponse<BrokerResponse>> get(@PathVariable String id) {
    return ok(brokerAdminService.get(id));
  }

  @PostMapping("/{id}/approve")
  public ResponseEntity<ApiResponse<BrokerResponse>> approve(@PathVariable String id, HttpServletRequest http) {
    return ok(brokerAdminService.approve(id, adminId(http)));
  }

  @PostMapping("/{id}/reject")
  public ResponseEntity<ApiResponse<BrokerResponse>> reject(
      @PathVariable String id, @RequestBody BrokerRejectRequest request, HttpServletRequest http) {
    return ok(brokerAdminService.reject(id, request == null ? null : request.getReason(), adminId(http)));
  }

  @PostMapping("/{id}/withdraw-invite")
  public ResponseEntity<ApiResponse<BrokerResponse>> withdrawInvite(
      @PathVariable String id, @RequestBody BrokerReasonRequest request, HttpServletRequest http) {
    return ok(brokerAdminService.withdrawInvite(id, request == null ? null : request.getReason(), adminId(http)));
  }

  @PostMapping("/{id}/suspend")
  public ResponseEntity<ApiResponse<BrokerResponse>> suspend(
      @PathVariable String id, @RequestBody BrokerReasonRequest request, HttpServletRequest http) {
    return ok(brokerAdminService.suspend(id, request == null ? null : request.getReason(), adminId(http)));
  }

  @PostMapping("/{id}/reinstate")
  public ResponseEntity<ApiResponse<BrokerResponse>> reinstate(
      @PathVariable String id, @RequestBody BrokerReasonRequest request, HttpServletRequest http) {
    return ok(brokerAdminService.reinstate(id, request == null ? null : request.getReason(), adminId(http)));
  }

  @PutMapping("/{id}/withdrawals-blocked")
  public ResponseEntity<ApiResponse<BrokerResponse>> withdrawalsBlocked(
      @PathVariable String id, @RequestBody BrokerWithdrawalsBlockedRequest request, HttpServletRequest http) {
    return ok(brokerAdminService.setWithdrawalsBlocked(id, request == null ? null : request.getBlocked(),
        request == null ? null : request.getReason(), adminId(http)));
  }

  /** What a move would cut; saves nothing. */
  @PostMapping("/{id}/move/preview")
  public ResponseEntity<ApiResponse<BrokerMovePreviewResponse>> movePreview(
      @PathVariable String id, @RequestBody BrokerMoveRequest request) {
    return ok(brokerMoveService.preview(id, request));
  }

  @PostMapping("/{id}/move")
  public ResponseEntity<ApiResponse<BrokerResponse>> move(
      @PathVariable String id, @RequestBody BrokerMoveRequest request, HttpServletRequest http) {
    return ok(brokerMoveService.move(adminId(http), id, request));
  }

  @PostMapping("/{id}/kyc/reveal")
  public ResponseEntity<ApiResponse<BrokerKycRevealResponse>> reveal(@PathVariable String id, HttpServletRequest http) {
    return ok(brokerAdminService.revealKyc(id, adminId(http)));
  }

  private static <T> ResponseEntity<ApiResponse<T>> ok(T body) {
    return ResponseEntity.ok(ApiResponse.success(body));
  }

  private static String adminId(HttpServletRequest request) {
    return (String) request.getAttribute(AdminSessions.ADMIN_ID_ATTRIBUTE);
  }
}
