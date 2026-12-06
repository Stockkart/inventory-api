package com.inventory.reminders.rest.controller;


import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.reminders.rest.dto.request.CreateReminderRequest;
import com.inventory.reminders.rest.dto.request.SnoozeReminderRequest;
import com.inventory.reminders.rest.dto.request.UpdateReminderRequest;
import com.inventory.reminders.rest.dto.response.ReminderDetailListResponse;
import com.inventory.reminders.rest.dto.response.ReminderDetailListWrapper;
import com.inventory.reminders.rest.dto.response.ReminderExpiryBucketsResponse;
import com.inventory.reminders.rest.dto.response.ReminderListResponse;
import com.inventory.reminders.rest.dto.response.ReminderResponse;
import com.inventory.reminders.service.ReminderService;
import com.inventory.reminders.validation.ReminderValidator;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reminders")
@Latency(module = "reminders")
@RecordRequestRate(module = "reminders")
@RecordStatusCodes(module = "reminders")
@RequiresEntitlement(PlanFeature.LOW_STOCK_NOTIFICATION)
public class ReminderController {

  @Autowired
  private ReminderService reminderService;

  @Autowired
  private ReminderValidator reminderValidator;

  // LIST by shop
  @GetMapping
  public ResponseEntity<ApiResponse<ReminderListResponse>> list(
    HttpServletRequest httpRequest,
    @RequestParam(defaultValue = "0") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    // Get shopId from request attributes (set by AuthenticationInterceptor)
    String shopId = (String) httpRequest.getAttribute("shopId");

    reminderValidator.validateShopId(shopId);
    return ResponseEntity.ok(ApiResponse.success(reminderService.list(shopId, page, size)));
  }

  // Detail LIST by shop
  @GetMapping("/details")
  public ResponseEntity<ApiResponse<ReminderDetailListWrapper>> detailList(
    HttpServletRequest httpRequest,
    @RequestParam(defaultValue = "0") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    // Get shopId from request attributes (set by AuthenticationInterceptor)
    String shopId = (String) httpRequest.getAttribute("shopId");

    reminderValidator.validateShopId(shopId);
    return ResponseEntity.ok(ApiResponse.success(reminderService.detailList(shopId, page, size)));
  }

  @GetMapping("/expiry-buckets")
  public ResponseEntity<ApiResponse<ReminderExpiryBucketsResponse>> expiryBuckets(
      HttpServletRequest httpRequest,
      @RequestParam(value = "expiringSoonDays", required = false) Integer expiringSoonDays) {
    String shopId = (String) httpRequest.getAttribute("shopId");
    reminderValidator.validateShopId(shopId);
    return ResponseEntity.ok(
        ApiResponse.success(reminderService.getExpiryBuckets(shopId, expiringSoonDays)));
  }

  @GetMapping("/{id}/details")
  public ResponseEntity<ApiResponse<ReminderDetailListResponse>> getDetail(
    @PathVariable String id
  ) {
    return ResponseEntity.ok(ApiResponse.success(reminderService.getDetail(id)));
  }


  // GET single reminder
  @GetMapping("/{id}")
  public ResponseEntity<ApiResponse<ReminderResponse>> get(@PathVariable String id) {
    return ResponseEntity.ok(ApiResponse.success(reminderService.get(id)));
  }

  // CREATE manual reminder
  @PostMapping
  public ResponseEntity<ApiResponse<ReminderResponse>> create(
    @RequestBody CreateReminderRequest request,
    HttpServletRequest httpRequest) {
    // Get shopId from request attributes (set by AuthenticationInterceptor)
    String shopId = (String) httpRequest.getAttribute("shopId");

    reminderValidator.validateShopId(shopId);

    // Set shopId from interceptor to ensure user can only create reminders for their shop
    request.setShopId(shopId);

    return ResponseEntity.ok(ApiResponse.success(reminderService.create(request)));
  }

  // UPDATE manual reminder
  @PutMapping("/{id}")
  public ResponseEntity<ApiResponse<ReminderResponse>> update(
    @PathVariable String id,
    @RequestBody UpdateReminderRequest request
  ) {
    return ResponseEntity.ok(ApiResponse.success(reminderService.update(id, request)));
  }

  // DELETE reminder
  @DeleteMapping("/{id}")
  public ResponseEntity<ApiResponse<Long>> delete(@PathVariable String id) {
    return ResponseEntity.ok(ApiResponse.success(reminderService.delete(id)));
  }

  // SNOOZE (already present)
  @PostMapping("/{id}/snooze")
  public ResponseEntity<ApiResponse<ReminderResponse>> snooze(
    @PathVariable String id,
    @RequestBody SnoozeReminderRequest request
  ) {
    return ResponseEntity.ok(ApiResponse.success(reminderService.snooze(id, request)));
  }
}
