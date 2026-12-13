package com.inventory.resource.rest.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Everything on a help video, for platform admins (includes inactive and non-public flags). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminTutorialResourceResponse {

  private String id;
  private String videoKey;
  private String title;
  private String description;
  private String youtubeUrl;
  private String youtubeVideoId;
  private TutorialResourceResponse.MediaResponse media;
  private List<String> routePaths;
  private List<String> excludeVerticals;
  private int sortOrder;
  private boolean active;
  /** Named explicitly: Lombok's {@code isPublic()} getter would otherwise serialise as "public". */
  @JsonProperty("isPublic")
  private boolean isPublic;
  private Instant createdAt;
  private Instant updatedAt;
  private String updatedByAdminId;
}
