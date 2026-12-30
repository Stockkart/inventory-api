package com.inventory.hr.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.hr.domain.model.PayslipTemplate;
import com.inventory.hr.rest.dto.request.UpdateHrSettingsRequest;
import com.inventory.hr.rest.dto.response.HrSettingsResponse;
import com.inventory.hr.rest.dto.response.HrSetupStatusResponse;
import com.inventory.hr.service.HrSettingsService;
import com.inventory.hr.service.PayslipService;
import com.inventory.hr.utils.HrRequestUtils;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * HR settings under {@code /api/v1/hr} rather than {@code /shops/active-shop/...} (design D7, N4
 * deviation), so the one RBAC prefix and the member's HR switch cover them too.
 */
@RestController
@RequestMapping("/api/v1/hr")
@Latency(module = "hr")
@RecordRequestRate(module = "hr")
@RecordStatusCodes(module = "hr")
public class HrSettingsController {

  @Autowired private HrSettingsService hrSettingsService;

  @Autowired private PayslipService payslipService;

  @GetMapping("/settings")
  public ResponseEntity<ApiResponse<HrSettingsResponse>> get(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(hrSettingsService.get(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request))));
  }

  /**
   * Needs {@code MANAGE_SETTINGS} (checked in the service), for every field including
   * {@code attendanceCapture.biometricApp} (R1.7); a refused request leaves the settings as they
   * were. The response carries {@code pairedEmployeeCount} (R1.9).
   */
  @PutMapping("/settings")
  public ResponseEntity<ApiResponse<HrSettingsResponse>> update(
      @RequestBody UpdateHrSettingsRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(hrSettingsService.update(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request), body)));
  }

  /**
   * The payslip as the unsaved template would print it (payslip-template T4), with made-up
   * figures: {@code MANAGE_SETTINGS}, checked in the service. HTML for the settings' preview
   * frame, which shows it without running scripts.
   */
  @PostMapping(value = "/settings/payslip-preview", produces = MediaType.TEXT_HTML_VALUE)
  public ResponseEntity<String> payslipPreview(@RequestBody PayslipTemplate body,
      HttpServletRequest request) {
    String html = payslipService.previewHtml(HrRequestUtils.requireUserId(request),
        HrRequestUtils.requireShopId(request), body);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(new MediaType("text", "html", StandardCharsets.UTF_8));
    headers.setCacheControl("no-store, no-transform");
    return ResponseEntity.ok().headers(headers).body(html);
  }

  @GetMapping("/setup-status")
  public ResponseEntity<ApiResponse<HrSetupStatusResponse>> setupStatus(
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(hrSettingsService.setupStatus(
        HrRequestUtils.requireUserId(request), HrRequestUtils.requireShopId(request))));
  }
}
