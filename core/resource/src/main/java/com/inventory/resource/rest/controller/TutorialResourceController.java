package com.inventory.resource.rest.controller;


import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.resource.rest.dto.response.TutorialResourceResponse;
import com.inventory.resource.service.TutorialResourceService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/resources")
@RequiredArgsConstructor
@Latency(module = "resource")
@RecordRequestRate(module = "resource")
@RecordStatusCodes(module = "resource")
public class TutorialResourceController {

  private final TutorialResourceService tutorialResourceService;

  /** List all active tutorial resources (authenticated). */
  @GetMapping
  public ResponseEntity<ApiResponse<List<TutorialResourceResponse>>> listResources() {
    return ResponseEntity.ok(ApiResponse.success(tutorialResourceService.listActive()));
  }

  /**
   * Resolve a resource by stable key (e.g. {@code stockkart-overview} for landing demo).
   * No sign-in needed; only videos marked public are returned.
   */
  @GetMapping("/key/{videoKey}")
  public ResponseEntity<ApiResponse<TutorialResourceResponse>> getByVideoKey(
      @PathVariable String videoKey) {
    return ResponseEntity.ok(ApiResponse.success(tutorialResourceService.getByVideoKey(videoKey)));
  }

  /**
   * Resources suggested for the current dashboard route (authenticated). {@code vertical} is the
   * shop's vertical id (e.g. {@code grocery}, {@code cafe}); videos excluding it are left out.
   * {@code media=r2} says the client plays hosted MP4s; without it, hosted-only videos are left
   * out so older web and desktop builds never show a video they cannot play.
   */
  @GetMapping("/for-route")
  public ResponseEntity<ApiResponse<List<TutorialResourceResponse>>> listForRoute(
      @RequestParam("path") String path,
      @RequestParam(value = "vertical", required = false) String vertical,
      @RequestParam(value = "media", required = false) String media) {
    boolean playsHosted = media != null && media.trim().equalsIgnoreCase("r2");
    return ResponseEntity.ok(
        ApiResponse.success(tutorialResourceService.listForRoute(path, vertical, playsHosted)));
  }
}
