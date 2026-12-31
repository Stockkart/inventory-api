package com.inventory.product.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.request.CafeCaptainRequest;
import com.inventory.product.rest.dto.request.CafeQrCashierActionRequest;
import com.inventory.product.rest.dto.request.CafeQrPaymentRequest;
import com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest;
import com.inventory.product.rest.dto.response.CafeCaptainChoices;
import com.inventory.product.rest.dto.response.CafeQrCashierOrderResponse;
import com.inventory.product.rest.dto.response.CafeQrGroupResponse;
import com.inventory.product.rest.dto.response.CafeQrKitchenResponse;
import com.inventory.product.rest.dto.response.CafeQrKotResponse;
import com.inventory.product.service.vertical.CafeCaptains;
import com.inventory.product.service.vertical.CafeQrCashierService;
import com.inventory.product.service.vertical.CafeTableMove;
import com.inventory.product.service.vertical.CafeTableOrderPrintService;
import com.inventory.user.api.port.StaffNamesPort;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The cashier's side of QR orders: the queue and what to do with each order. shopId and userId
 * come from request attributes, never the body.
 */
@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/api/v1/cafe")
@RequiresEntitlement(PlanFeature.CAFE_QR_ORDERING)
public class CafeQrCashierController {

  private final CafeQrCashierService service;

  private final CafeTableOrderPrintService printing;

  private final StaffNamesPort staffNames;

  private final CafeTableMove tableMove;

  private final CafeCaptains captains;

  public CafeQrCashierController(
      CafeQrCashierService service,
      CafeTableOrderPrintService printing,
      StaffNamesPort staffNames,
      CafeTableMove tableMove,
      CafeCaptains captains) {
    this.service = service;
    this.printing = printing;
    this.staffNames = staffNames;
    this.tableMove = tableMove;
    this.captains = captains;
  }

  /**
   * Employees' names only, as the earlier web asks (kept for it); empty when the plan has no HR.
   * The picker uses {@link #captainChoices}.
   */
  @GetMapping("/captains")
  public ResponseEntity<ApiResponse<List<String>>> captains(HttpServletRequest request) {
    return ok(staffNames.activeNames(shopId(request)));
  }

  /**
   * The captain picker (cafe-dine-in-ux I6): employees and the shop's logins merged by name, each
   * marked EMPLOYEE or LOGIN, and the shop's recent captains. Logins are listed without HR too.
   */
  @GetMapping("/captain-choices")
  public ResponseEntity<ApiResponse<CafeCaptainChoices>> captainChoices(HttpServletRequest request) {
    return ok(captains.choices(shopId(request)));
  }

  @PutMapping("/table-groups/{groupId}/captain")
  public ResponseEntity<ApiResponse<Void>> captain(
      @PathVariable String groupId, @RequestBody CafeCaptainRequest body, HttpServletRequest request) {
    service.setCaptain(shopId(request), groupId, body.getName());
    return ok(null);
  }

  @GetMapping("/table-orders/kitchen")
  public ResponseEntity<ApiResponse<CafeQrKitchenResponse>> kitchen(HttpServletRequest request) {
    return ok(service.kitchen(shopId(request)));
  }

  @PostMapping("/table-orders/{orderId}/delivered")
  public ResponseEntity<ApiResponse<CafeQrCashierOrderResponse>> delivered(
      @PathVariable String orderId, HttpServletRequest request) {
    return ok(service.delivered(shopId(request), orderId, true));
  }

  @DeleteMapping("/table-orders/{orderId}/delivered")
  public ResponseEntity<ApiResponse<CafeQrCashierOrderResponse>> undoDelivered(
      @PathVariable String orderId, HttpServletRequest request) {
    return ok(service.delivered(shopId(request), orderId, false));
  }

  /** The same documents one by one (base64), for the desktop app: one print job takes one paper length. */
  @PostMapping("/table-orders/{orderId}/print-parts")
  public ResponseEntity<ApiResponse<List<byte[]>>> printParts(
      @PathVariable String orderId,
      @RequestParam(defaultValue = "true") boolean bill,
      @RequestParam(required = false) Boolean reprint,
      HttpServletRequest request) {
    return ok(printing.parts(shopId(request), orderId, bill, reprint));
  }

  /** The order's kitchen tickets and, with {@code bill}, its own bill, as one PDF. */
  @PostMapping("/table-orders/{orderId}/print")
  public ResponseEntity<byte[]> print(
      @PathVariable String orderId,
      @RequestParam(defaultValue = "true") boolean bill,
      @RequestParam(required = false) Boolean reprint,
      HttpServletRequest request) {
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_PDF)
        .body(printing.print(shopId(request), orderId, bill, reprint));
  }

  @GetMapping("/table-orders")
  public ResponseEntity<ApiResponse<List<CafeQrCashierOrderResponse>>> queue(HttpServletRequest request) {
    return ok(service.queue(shopId(request)));
  }

  @GetMapping("/table-groups")
  public ResponseEntity<ApiResponse<List<CafeQrGroupResponse>>> openGroups(
      @RequestParam(defaultValue = "false") boolean prepaidUnsettled, HttpServletRequest request) {
    return ok(service.openGroups(shopId(request), prepaidUnsettled));
  }

  @PatchMapping("/table-orders/{orderId}")
  public ResponseEntity<ApiResponse<CafeQrCashierOrderResponse>> edit(
      @PathVariable String orderId, @RequestBody CafeQrPlaceOrderRequest body, HttpServletRequest request) {
    return ok(service.edit(shopId(request), orderId, body));
  }

  @PostMapping("/table-orders/{orderId}/payments")
  public ResponseEntity<ApiResponse<CafeQrCashierOrderResponse>> pay(
      @PathVariable String orderId, @RequestBody CafeQrPaymentRequest body, HttpServletRequest request) {
    return ok(service.addPayment(shopId(request), userId(request), orderId, body));
  }

  @PostMapping("/table-orders/{orderId}/refunds")
  public ResponseEntity<ApiResponse<CafeQrCashierOrderResponse>> refund(
      @PathVariable String orderId, @RequestBody CafeQrPaymentRequest body, HttpServletRequest request) {
    return ok(service.addRefund(shopId(request), userId(request), orderId, body));
  }

  @PostMapping("/table-orders/{orderId}/reject")
  public ResponseEntity<ApiResponse<CafeQrCashierOrderResponse>> reject(
      @PathVariable String orderId, @RequestBody(required = false) CafeQrCashierActionRequest body, HttpServletRequest request) {
    return ok(service.reject(shopId(request), userId(request), orderId, body == null ? null : body.getReason()));
  }

  @PostMapping("/table-orders/{orderId}/move")
  public ResponseEntity<ApiResponse<CafeQrCashierOrderResponse>> move(
      @PathVariable String orderId, @RequestBody CafeQrCashierActionRequest body, HttpServletRequest request) {
    return ok(service.move(shopId(request), orderId, body.getGroupId()));
  }

  @PostMapping("/table-orders/{orderId}/kot")
  public ResponseEntity<ApiResponse<CafeQrKotResponse>> kot(
      @PathVariable String orderId, HttpServletRequest request) {
    return ok(service.kot(shopId(request), userId(request), orderId));
  }

  @PostMapping("/table-groups/{groupId}/merge")
  public ResponseEntity<ApiResponse<Void>> merge(
      @PathVariable String groupId, @RequestBody CafeQrCashierActionRequest body, HttpServletRequest request) {
    service.mergeGroups(shopId(request), groupId, body.getGroupId());
    return ok(null);
  }

  /** Moves the guest to another table of the shop (cafe-dine-in-ux H3). */
  @PostMapping("/table-groups/{groupId}/table")
  public ResponseEntity<ApiResponse<Void>> moveToTable(
      @PathVariable String groupId, @RequestBody CafeQrCashierActionRequest body, HttpServletRequest request) {
    tableMove.move(shopId(request), groupId, body.getTableId());
    return ok(null);
  }

  @PostMapping("/table-groups/{groupId}/close")
  public ResponseEntity<ApiResponse<Void>> close(@PathVariable String groupId, HttpServletRequest request) {
    service.closeGroup(shopId(request), userId(request), groupId);
    return ok(null);
  }

  private static <T> ResponseEntity<ApiResponse<T>> ok(T body) {
    return ResponseEntity.ok(ApiResponse.success(body));
  }

  private static String shopId(HttpServletRequest request) {
    return (String) request.getAttribute("shopId");
  }

  private static String userId(HttpServletRequest request) {
    return (String) request.getAttribute("userId");
  }
}
