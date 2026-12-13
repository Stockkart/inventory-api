package com.inventory.resource.domain.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A help video linked by a stable {@code videoKey} (e.g. {@code stockkart-overview}) and
 * optionally mapped to dashboard routes for the page help panel.
 *
 * <p>The video is either on YouTube ({@code youtubeUrl} / {@code youtubeVideoId}) or a set of MP4
 * files we host ({@link #media}); when {@code media} is set the web plays it instead of YouTube.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "help_videos")
public class TutorialResource {

  @Id
  private String id;

  /**
   * Unique slug used by API clients (e.g. {@code stockkart-overview}, {@code help-scan-sell}).
   * Uniqueness comes from {@code HelpVideoIndexMigration}: automatic index creation is off.
   */
  @Indexed(unique = true)
  private String videoKey;

  private String title;

  private String description;

  /** Full YouTube watch URL. */
  private String youtubeUrl;

  /** Extracted id for embeds (e.g. {@code dQw4w9WgXcQ}). */
  private String youtubeVideoId;

  /** MP4 files we host (Cloudflare R2 behind the media domain); null for YouTube videos. */
  private Media media;

  /**
   * Dashboard paths this resource applies to (e.g. {@code /dashboard/product-entry}).
   * Empty list means the resource is only reachable by {@code videoKey}, not route matching.
   */
  @Builder.Default
  private List<String> routePaths = new ArrayList<>();

  /**
   * Shop verticals that must not see this video on its routes (e.g. {@code cafe}, whose
   * Ingredient Registration shares {@code /dashboard/product-entry} with retail Product Entry).
   */
  @Builder.Default
  private List<String> excludeVerticals = new ArrayList<>();

  @Builder.Default
  private int sortOrder = 0;

  @Builder.Default
  private boolean active = true;

  /** When true, {@code GET /api/v1/resources/key/{videoKey}} works without auth. */
  @Builder.Default
  private boolean isPublic = false;

  private Instant createdAt;
  private Instant updatedAt;

  /** Platform admin who last saved it through {@code /api/v1/admin/resources}. */
  private String updatedByAdminId;

  /** Hosted video files. */
  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Media {
    /** Where the files live; only {@code R2} today. */
    private String provider;

    /** The same video at different heights (e.g. 1080 and 720), largest first. */
    @Builder.Default
    private List<Source> sources = new ArrayList<>();

    private String posterUrl;

    private Integer durationSec;
  }

  /** One MP4 file of a hosted video. */
  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Source {
    private String url;
    private Integer height;
  }
}
