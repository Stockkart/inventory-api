package com.inventory.hr.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.hr.rest.dto.request.CreateNoticeRequest;
import com.inventory.hr.rest.dto.response.NoticeRecipientResponse;
import com.inventory.hr.rest.dto.response.NoticeResponse;
import com.inventory.hr.rest.dto.response.NoticesPageResponse;
import com.inventory.hr.service.NoticeService;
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
 * Notices on the web (team-app-requests-notices R3.1–R3.2): who they can go to, send, list with
 * read counts, one with who read it, withdraw. SEND_NOTICES, checked in the service.
 */
@RestController
@RequestMapping("/api/v1/hr/notices")
@Latency(module = "hr")
@RecordRequestRate(module = "hr")
@RecordStatusCodes(module = "hr")
public class NoticeController {

  @Autowired private NoticeService noticeService;

  @GetMapping
  public ResponseEntity<ApiResponse<NoticesPageResponse>> list(
      @RequestParam(required = false) Integer page,
      @RequestParam(required = false) Integer size, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(noticeService.list(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), page,
        size)));
  }

  @GetMapping("/recipients")
  public ResponseEntity<ApiResponse<List<NoticeRecipientResponse>>> recipients(
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(noticeService.recipients(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request))));
  }

  @GetMapping("/{id}")
  public ResponseEntity<ApiResponse<NoticeResponse>> get(@PathVariable String id,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(noticeService.get(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), id)));
  }

  @PostMapping
  public ResponseEntity<ApiResponse<NoticeResponse>> create(
      @RequestBody(required = false) CreateNoticeRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(noticeService.create(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), body)));
  }

  @PostMapping("/{id}/withdraw")
  public ResponseEntity<ApiResponse<NoticeResponse>> withdraw(@PathVariable String id,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(noticeService.withdraw(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), id)));
  }
}
