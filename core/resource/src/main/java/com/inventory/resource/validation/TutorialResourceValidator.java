package com.inventory.resource.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.resource.rest.dto.request.UpsertTutorialResourceRequest;
import com.inventory.resource.rest.dto.request.UpsertTutorialResourceRequest.MediaRequest;
import com.inventory.resource.rest.dto.request.UpsertTutorialResourceRequest.SourceRequest;
import com.inventory.resource.utils.YoutubeUrlUtils;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Checks an admin's help-video save. Hosted media must sit under the configured media base URL
 * (our own public bucket), so a saved record can never point the help player at another site.
 */
@Component
public class TutorialResourceValidator {

  public static final String PROVIDER_R2 = "R2";

  private static final Pattern VIDEO_KEY = Pattern.compile("^[a-z0-9-]{3,80}$");
  private static final Pattern ROUTE_PATH = Pattern.compile("^/dashboard(/[a-z0-9-]+)*$");
  private static final Pattern YOUTUBE_HOST =
      Pattern.compile("^https://(www\\.|m\\.)?(youtube\\.com|youtu\\.be)/");
  private static final Pattern VERTICAL = Pattern.compile("^[a-z0-9-]{1,40}$");
  static final int MAX_TITLE = 120;
  static final int MAX_DESCRIPTION = 500;
  static final int MAX_URL = 300;
  static final int MAX_ROUTES = 20;
  static final int MAX_VERTICALS = 10;
  static final int MAX_SOURCES = 4;
  static final int MAX_DURATION_SEC = 60 * 60;

  private final String mediaBaseUrl;

  public TutorialResourceValidator(
      @Value("${help.media.base-url:https://media.stockkart.co.in/help/}") String mediaBaseUrl) {
    String base = mediaBaseUrl == null ? "" : mediaBaseUrl.trim();
    if (!base.startsWith("https://") || !base.endsWith("/")) {
      throw new IllegalStateException(
          "help.media.base-url must be an https URL ending in '/', got: " + mediaBaseUrl);
    }
    this.mediaBaseUrl = base;
  }

  public String mediaBaseUrl() {
    return mediaBaseUrl;
  }

  public void validateKey(String videoKey) {
    if (videoKey == null || !VIDEO_KEY.matcher(videoKey).matches()) {
      throw new ValidationException(
          "videoKey must be 3–80 characters of lowercase letters, digits and '-'");
    }
  }

  public void validateUpsert(String videoKey, UpsertTutorialResourceRequest request) {
    validateKey(videoKey);
    if (request == null) {
      throw new ValidationException("Request body is required");
    }
    Set<String> errors = new LinkedHashSet<>();
    if (isBlank(request.getTitle())) {
      errors.add("title is required");
    } else if (request.getTitle().trim().length() > MAX_TITLE) {
      errors.add("title must be at most " + MAX_TITLE + " characters");
    }
    if (request.getDescription() != null && request.getDescription().length() > MAX_DESCRIPTION) {
      errors.add("description must be at most " + MAX_DESCRIPTION + " characters");
    }
    checkRoutes(request.getRoutePaths(), errors);
    checkVerticals(request.getExcludeVerticals(), errors);
    if (request.getSortOrder() != null && (request.getSortOrder() < 0 || request.getSortOrder() > 10_000)) {
      errors.add("sortOrder must be between 0 and 10000");
    }

    // A full replace must say both flags: a re-save that forgot isPublic would quietly unpublish
    // the landing demo, and a forgotten active would switch a video on.
    if (request.getIsPublic() == null) {
      errors.add("isPublic is required (true or false)");
    }
    if (request.getActive() == null) {
      errors.add("active is required (true or false)");
    }
    boolean hasYoutube = !isBlank(request.getYoutubeUrl());
    if (hasYoutube) {
      if (request.getYoutubeUrl().length() > MAX_URL
          || !YOUTUBE_HOST.matcher(request.getYoutubeUrl().trim()).find()
          || YoutubeUrlUtils.extractVideoId(request.getYoutubeUrl()) == null) {
        errors.add("youtubeUrl is not a YouTube video link");
      }
    }
    if (request.getMedia() != null) {
      checkMedia(request.getMedia(), errors);
    } else if (!hasYoutube) {
      errors.add("a video needs media or a youtubeUrl");
    }
    if (!errors.isEmpty()) {
      throw new ValidationException(errors);
    }
  }

  private void checkRoutes(List<String> routes, Set<String> errors) {
    if (routes == null) {
      return;
    }
    if (routes.size() > MAX_ROUTES) {
      errors.add("at most " + MAX_ROUTES + " routePaths");
      return;
    }
    for (String route : routes) {
      if (route == null || route.length() > 120 || !ROUTE_PATH.matcher(route).matches()) {
        errors.add("routePaths must be dashboard paths like /dashboard/scan-sell, got: " + route);
      }
    }
  }

  private void checkVerticals(List<String> verticals, Set<String> errors) {
    if (verticals == null) {
      return;
    }
    if (verticals.size() > MAX_VERTICALS) {
      errors.add("at most " + MAX_VERTICALS + " excludeVerticals");
      return;
    }
    for (String vertical : verticals) {
      if (vertical == null || !VERTICAL.matcher(vertical.trim().toLowerCase(Locale.ROOT)).matches()) {
        errors.add("excludeVerticals must be vertical ids like cafe, got: " + vertical);
      }
    }
  }

  private void checkMedia(MediaRequest media, Set<String> errors) {
    if (!PROVIDER_R2.equals(media.getProvider())) {
      errors.add("media.provider must be " + PROVIDER_R2);
    }
    List<SourceRequest> sources = media.getSources();
    if (sources == null || sources.isEmpty()) {
      errors.add("media.sources needs at least one file");
    } else if (sources.size() > MAX_SOURCES) {
      errors.add("media.sources allows at most " + MAX_SOURCES + " files");
    } else {
      for (SourceRequest source : sources) {
        if (source == null || !isOurMedia(source.getUrl(), ".mp4")) {
          errors.add("media.sources urls must be .mp4 files under " + mediaBaseUrl);
        }
        if (source != null && (source.getHeight() == null || source.getHeight() < 144 || source.getHeight() > 2160)) {
          errors.add("media.sources height must be between 144 and 2160");
        }
      }
    }
    if (media.getPosterUrl() != null && !isOurMedia(media.getPosterUrl(), ".jpg")) {
      errors.add("media.posterUrl must be a .jpg under " + mediaBaseUrl);
    }
    if (media.getDurationSec() != null
        && (media.getDurationSec() < 1 || media.getDurationSec() > MAX_DURATION_SEC)) {
      errors.add("media.durationSec must be between 1 and " + MAX_DURATION_SEC);
    }
  }

  /** Under our base URL, no traversal, query or fragment, plain path characters only. */
  private boolean isOurMedia(String url, String extension) {
    if (url == null || url.length() > MAX_URL || !url.startsWith(mediaBaseUrl)) {
      return false;
    }
    String rest = url.substring(mediaBaseUrl.length());
    return rest.matches("[a-z0-9][a-z0-9/_.-]*") && !rest.contains("..") && !rest.contains("//")
        && rest.endsWith(extension);
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }
}
