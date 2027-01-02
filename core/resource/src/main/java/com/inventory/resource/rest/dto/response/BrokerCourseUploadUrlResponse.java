package com.inventory.resource.rest.dto.response;

import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Where the admin's browser PUTs a course file, and the address it is served from afterwards. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BrokerCourseUploadUrlResponse {
  /** Presigned PUT, valid for 15 minutes. */
  private String uploadUrl;
  /** The URL to store on the lesson. */
  private String publicUrl;
  /** Headers the PUT must send exactly (they are part of the signature). */
  private Map<String, String> headers;
}
