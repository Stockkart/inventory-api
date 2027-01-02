package com.inventory.hr.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.rest.dto.request.PunchStaffCardRequest;
import com.inventory.hr.rest.dto.request.ScanStaffCardRequest;
import com.inventory.hr.rest.dto.request.StaffCardsRequest;
import com.inventory.hr.rest.dto.response.ScannedStaffCardResponse;
import com.inventory.hr.rest.dto.response.StaffCardResponse;
import com.inventory.hr.service.StaffCardService;
import com.inventory.hr.utils.HrRequestUtils;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Staff QR cards: print and replace (ADD_EDIT_EMPLOYEES), scan and confirm (MARK_ATTENDANCE).
 * Permissions are checked in {@link StaffCardService}. All POST: the card never goes in a URL.
 */
@RestController
@RequestMapping("/api/v1/hr/attendance/cards")
@Latency(module = "hr")
@RecordRequestRate(module = "hr")
@RecordStatusCodes(module = "hr")
@RequiresEntitlement(PlanFeature.BIOMETRIC_ATTENDANCE)
public class StaffCardController {

  @Autowired private StaffCardService cardService;

  /** The cards of up to 100 current employees, ready to print. */
  @PostMapping
  public ResponseEntity<ApiResponse<List<StaffCardResponse>>> cards(
      @RequestBody(required = false) StaffCardsRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cardService.cards(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request),
        require(body).getEmployeeIds())));
  }

  /** A new card for a lost one; the old one stops working. */
  @PostMapping("/{employeeId}/replace")
  public ResponseEntity<ApiResponse<StaffCardResponse>> replace(@PathVariable String employeeId,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cardService.replace(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request),
        employeeId)));
  }

  /** Whose card it is; stores nothing. */
  @PostMapping("/scan")
  public ResponseEntity<ApiResponse<ScannedStaffCardResponse>> scan(
      @RequestBody(required = false) ScanStaffCardRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cardService.scan(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request),
        require(body).getCard())));
  }

  /** The manager confirmed: one check-in or check-out. */
  @PostMapping("/punch")
  public ResponseEntity<ApiResponse<ScannedStaffCardResponse>> punch(
      @RequestBody(required = false) PunchStaffCardRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cardService.punch(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request),
        require(body))));
  }

  private static <T> T require(T body) {
    if (body == null) {
      throw new ValidationException("A request body is required");
    }
    return body;
  }
}
