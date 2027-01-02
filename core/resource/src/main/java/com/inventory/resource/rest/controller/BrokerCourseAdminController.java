package com.inventory.resource.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.resource.rest.dto.request.CreateBrokerCourseUploadUrlRequest;
import com.inventory.resource.rest.dto.request.ReorderBrokerCourseRequest;
import com.inventory.resource.rest.dto.request.UpsertBrokerCourseSectionRequest;
import com.inventory.resource.rest.dto.response.AdminBrokerCourseResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseProgressResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseSectionResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseUploadUrlResponse;
import com.inventory.resource.service.BrokerCourseAdminService;
import com.inventory.resource.service.BrokerCourseMediaService;
import com.inventory.resource.service.BrokerCourseProgressService;
import com.inventory.user.api.AdminSessions;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The broker course for platform admins: content, order, uploads and each broker's progress.
 * Admins only: AdminAuthenticationInterceptor guards /api/v1/admin/**; a broker session is refused there.
 */
@RestController
@RequestMapping("/api/v1/admin/broker-course")
@RequiredArgsConstructor
@Latency(module = "resource")
@RecordRequestRate(module = "resource")
@RecordStatusCodes(module = "resource")
public class BrokerCourseAdminController {

  private final BrokerCourseAdminService adminService;
  private final BrokerCourseMediaService mediaService;
  private final BrokerCourseProgressService progressService;

  @GetMapping
  public ResponseEntity<ApiResponse<AdminBrokerCourseResponse>> course() {
    return ResponseEntity.ok(ApiResponse.success(adminService.course()));
  }

  @PostMapping("/sections")
  public ResponseEntity<ApiResponse<BrokerCourseSectionResponse>> create(
      @RequestBody UpsertBrokerCourseSectionRequest request, HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(adminService.create(request, adminId(http))));
  }

  @PutMapping("/sections/{id}")
  public ResponseEntity<ApiResponse<BrokerCourseSectionResponse>> update(
      @PathVariable String id,
      @RequestBody UpsertBrokerCourseSectionRequest request,
      HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(adminService.update(id, request, adminId(http))));
  }

  @DeleteMapping("/sections/{id}")
  public ResponseEntity<ApiResponse<Void>> delete(@PathVariable String id, HttpServletRequest http) {
    adminService.delete(id, adminId(http));
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  @PutMapping("/order")
  public ResponseEntity<ApiResponse<AdminBrokerCourseResponse>> reorder(
      @RequestBody ReorderBrokerCourseRequest request, HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(adminService.reorder(request, adminId(http))));
  }

  @PostMapping("/media/upload-url")
  public ResponseEntity<ApiResponse<BrokerCourseUploadUrlResponse>> uploadUrl(
      @RequestBody CreateBrokerCourseUploadUrlRequest request) {
    return ResponseEntity.ok(ApiResponse.success(mediaService.createUploadUrl(request)));
  }

  @GetMapping("/progress")
  public ResponseEntity<ApiResponse<BrokerCourseProgressResponse>> progress() {
    return ResponseEntity.ok(ApiResponse.success(progressService.progress()));
  }

  private static String adminId(HttpServletRequest request) {
    return (String) request.getAttribute(AdminSessions.ADMIN_ID_ATTRIBUTE);
  }
}
