package com.inventory.resource.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TutorialResourceResponse {

  private String id;
  private String videoKey;
  private String title;
  private String description;
  private String youtubeUrl;
  private String youtubeVideoId;
  /** Hosted MP4 files; null for YouTube videos. Older web clients ignore it. */
  private MediaResponse media;
  private List<String> routePaths;
  private int sortOrder;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MediaResponse {
    private String provider;
    private List<SourceResponse> sources;
    private String posterUrl;
    private Integer durationSec;
  }

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class SourceResponse {
    private String url;
    private Integer height;
  }
}
