package com.inventory.hr.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.hr.rest.dto.request.DecideProfileChangeRequest;
import com.inventory.hr.rest.dto.response.ProfileChangeRequestResponse;
import com.inventory.hr.service.ProfileChangeService;
import com.inventory.hr.utils.HrRequestUtils;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Employees → "Profile changes" (team-app-fixes R10.3): workers' name/phone changes waiting for
 * approval. ADD_EDIT_EMPLOYEES, checked in {@link ProfileChangeService}.
 */
@RestController
@RequestMapping("/api/v1/hr/profile-changes")
@Latency(module = "hr")
@RecordRequestRate(module = "hr")
@RecordStatusCodes(module = "hr")
public class ProfileChangeController {

  @Autowired private ProfileChangeService profileChangeService;

  /** {@code status} PENDING (default), APPROVED, REJECTED or WITHDRAWN; newest first, 100 at most. */
  @GetMapping
  public ResponseEntity<ApiResponse<List<ProfileChangeRequestResponse>>> list(
      @RequestParam(required = false) String status, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(profileChangeService.list(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), status)));
  }

  @PostMapping("/{id}/approve")
  public ResponseEntity<ApiResponse<ProfileChangeRequestResponse>> approve(
      @PathVariable String id, @RequestBody(required = false) DecideProfileChangeRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(profileChangeService.approve(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), id,
        body != null ? body.getNote() : null)));
  }

  @PostMapping("/{id}/reject")
  public ResponseEntity<ApiResponse<ProfileChangeRequestResponse>> reject(
      @PathVariable String id, @RequestBody(required = false) DecideProfileChangeRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(profileChangeService.reject(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), id,
        body != null ? body.getNote() : null)));
  }
}
