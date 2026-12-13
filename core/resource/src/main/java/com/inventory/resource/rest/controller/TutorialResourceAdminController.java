package com.inventory.resource.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.resource.rest.dto.request.TutorialResourceActiveRequest;
import com.inventory.resource.rest.dto.request.UpsertTutorialResourceRequest;
import com.inventory.resource.rest.dto.response.AdminTutorialResourceResponse;
import com.inventory.resource.service.TutorialResourceAdminService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Help videos for platform admins: the upload script now, the admin app later. Admins only:
 * AdminAuthenticationInterceptor guards /api/v1/admin/** and sets the {@code adminId} attribute.
 */
@RestController
@RequestMapping("/api/v1/admin/resources")
@RequiredArgsConstructor
@Latency(module = "resource")
@RecordRequestRate(module = "resource")
@RecordStatusCodes(module = "resource")
public class TutorialResourceAdminController {

  /** Same name as {@code AdminSessions.ADMIN_ID_ATTRIBUTE}; this module may not import user. */
  static final String ADMIN_ID_ATTRIBUTE = "adminId";

  private final TutorialResourceAdminService adminService;

  @GetMapping
  public ResponseEntity<ApiResponse<List<AdminTutorialResourceResponse>>> list() {
    return ResponseEntity.ok(ApiResponse.success(adminService.listAll()));
  }

  @PutMapping("/{videoKey}")
  public ResponseEntity<ApiResponse<AdminTutorialResourceResponse>> upsert(
      @PathVariable String videoKey,
      @RequestBody UpsertTutorialResourceRequest request,
      HttpServletRequest httpRequest) {
    return ResponseEntity.ok(
        ApiResponse.success(adminService.upsert(videoKey, request, actor(httpRequest))));
  }

  @PatchMapping("/{videoKey}/active")
  public ResponseEntity<ApiResponse<AdminTutorialResourceResponse>> setActive(
      @PathVariable String videoKey,
      @RequestBody TutorialResourceActiveRequest request,
      HttpServletRequest httpRequest) {
    return ResponseEntity.ok(
        ApiResponse.success(adminService.setActive(videoKey, request, actor(httpRequest))));
  }

  private static String actor(HttpServletRequest request) {
    return (String) request.getAttribute(ADMIN_ID_ATTRIBUTE);
  }
}
