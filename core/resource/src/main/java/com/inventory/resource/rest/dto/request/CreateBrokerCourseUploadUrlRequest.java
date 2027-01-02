package com.inventory.resource.rest.dto.request;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A file an admin is about to upload for a lesson: a video or its poster image. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateBrokerCourseUploadUrlRequest {
  private String fileName;
  /** {@code video/mp4}, {@code image/jpeg}, {@code image/png} or {@code image/webp}. */
  private String contentType;
}
