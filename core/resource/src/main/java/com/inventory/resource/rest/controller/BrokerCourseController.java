package com.inventory.resource.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.resource.rest.dto.request.SubmitBrokerCourseQuizRequest;
import com.inventory.resource.rest.dto.response.BrokerCourseQuizResultResponse;
import com.inventory.resource.rest.dto.response.BrokerCourseResponse;
import com.inventory.resource.service.BrokerCourseService;
import com.inventory.user.api.BrokerSessions;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A broker's own course: videos, ticks and quizzes. BrokerAuthenticationInterceptor guards
 * /api/v1/broker/** and sets the broker id; every broker status it lets through may use the course.
 */
@RestController
@RequestMapping("/api/v1/broker/course")
@RequiredArgsConstructor
@Latency(module = "resource")
@RecordRequestRate(module = "resource")
@RecordStatusCodes(module = "resource")
public class BrokerCourseController {

  private final BrokerCourseService courseService;

  @GetMapping
  public ResponseEntity<ApiResponse<BrokerCourseResponse>> course(HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(courseService.course(brokerId(http))));
  }

  @PostMapping("/lessons/{lessonId}/watched")
  public ResponseEntity<ApiResponse<Void>> watched(@PathVariable String lessonId, HttpServletRequest http) {
    courseService.markLessonWatched(brokerId(http), lessonId);
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  @PostMapping("/sections/{sectionId}/quiz")
  public ResponseEntity<ApiResponse<BrokerCourseQuizResultResponse>> submitQuiz(
      @PathVariable String sectionId,
      @RequestBody(required = false) SubmitBrokerCourseQuizRequest request,
      HttpServletRequest http) {
    return ResponseEntity.ok(
        ApiResponse.success(courseService.submitQuiz(brokerId(http), sectionId, request)));
  }

  private static String brokerId(HttpServletRequest request) {
    return (String) request.getAttribute(BrokerSessions.BROKER_ID_ATTRIBUTE);
  }
}
