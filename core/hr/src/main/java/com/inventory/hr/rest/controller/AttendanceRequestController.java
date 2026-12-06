package com.inventory.hr.rest.controller;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.hr.rest.dto.request.DecideAttendanceRequestRequest;
import com.inventory.hr.rest.dto.response.AttendanceRequestResponse;
import com.inventory.hr.rest.dto.response.AttendanceRequestsPageResponse;
import com.inventory.hr.service.AttendanceRequestService;
import com.inventory.hr.utils.HrRequestUtils;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import jakarta.servlet.http.HttpServletRequest;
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
 * Workers' attendance requests on the web (team-app-requests-notices R2.3): list, approve with
 * the asked or corrected times, reject with a note. MARK_ATTENDANCE, checked in the service.
 */
@RestController
@RequestMapping("/api/v1/hr/attendance-requests")
@Latency(module = "hr")
@RecordRequestRate(module = "hr")
@RecordStatusCodes(module = "hr")
@RequiresEntitlement(PlanFeature.BIOMETRIC_ATTENDANCE)
public class AttendanceRequestController {

  @Autowired private AttendanceRequestService requestService;

  @GetMapping
  public ResponseEntity<ApiResponse<AttendanceRequestsPageResponse>> list(
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Integer page,
      @RequestParam(required = false) Integer size, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(requestService.list(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), status,
        page, size)));
  }

  @PostMapping("/{id}/approve")
  public ResponseEntity<ApiResponse<AttendanceRequestResponse>> approve(@PathVariable String id,
      @RequestBody(required = false) DecideAttendanceRequestRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(requestService.approve(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), id, body)));
  }

  @PostMapping("/{id}/reject")
  public ResponseEntity<ApiResponse<AttendanceRequestResponse>> reject(@PathVariable String id,
      @RequestBody(required = false) DecideAttendanceRequestRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(requestService.reject(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), id, body)));
  }
}
