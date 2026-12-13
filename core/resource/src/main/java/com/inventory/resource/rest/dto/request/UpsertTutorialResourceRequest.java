package com.inventory.resource.rest.dto.request;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Full create-or-replace of one help video, keyed by the path's {@code videoKey}. A video needs
 * either {@code media} (hosted MP4s) or {@code youtubeUrl}.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpsertTutorialResourceRequest {

  private String title;
  private String description;
  private String youtubeUrl;
  private MediaRequest media;
  private List<String> routePaths;
  private List<String> excludeVerticals;
  private Integer sortOrder;
  /** Required. */
  private Boolean active;
  /** Required. Public videos can be fetched by key without signing in (landing "Watch Demo"). */
  private Boolean isPublic;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MediaRequest {
    /** Only {@code R2}. */
    private String provider;
    private List<SourceRequest> sources;
    private String posterUrl;
    private Integer durationSec;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class SourceRequest {
    private String url;
    private Integer height;
  }
}
