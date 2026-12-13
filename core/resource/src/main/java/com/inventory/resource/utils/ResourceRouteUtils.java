package com.inventory.resource.utils;

import com.inventory.resource.domain.model.TutorialResource;
import java.util.Locale;

public final class ResourceRouteUtils {

  private ResourceRouteUtils() {}

  public static String normalizePath(String rawPath) {
    if (rawPath == null || rawPath.isBlank()) {
      return "/dashboard";
    }
    String path = rawPath.trim();
    if (!path.startsWith("/")) {
      path = "/" + path;
    }
    if (path.length() > 1 && path.endsWith("/")) {
      path = path.substring(0, path.length() - 1);
    }
    return path;
  }

  /** Lower-cased, trimmed vertical id; null when blank (= the caller did not say). */
  public static String normalizeVertical(String rawVertical) {
    if (rawVertical == null || rawVertical.isBlank()) {
      return null;
    }
    return rawVertical.trim().toLowerCase(Locale.ROOT);
  }

  /**
   * False when the shop's vertical is in the video's {@code excludeVerticals}. A request that does
   * not name a vertical sees every video, as before verticals were added.
   */
  public static boolean appliesToVertical(TutorialResource resource, String vertical) {
    String wanted = normalizeVertical(vertical);
    if (wanted == null || resource.getExcludeVerticals() == null) {
      return true;
    }
    for (String excluded : resource.getExcludeVerticals()) {
      if (wanted.equals(normalizeVertical(excluded))) {
        return false;
      }
    }
    return true;
  }

  /**
   * False for a video we host (no YouTube link) when the client did not say it can play hosted
   * media: web and desktop builds from before hosted videos would show a dead "Watch on YouTube"
   * link for it. New clients send {@code media=r2}.
   */
  public static boolean playableBy(TutorialResource resource, boolean clientPlaysHosted) {
    if (clientPlaysHosted) {
      return true;
    }
    boolean hasYoutube = resource.getYoutubeUrl() != null && !resource.getYoutubeUrl().isBlank();
    return resource.getMedia() == null || hasYoutube;
  }

  public static boolean matchesRoute(TutorialResource resource, String path) {
    if (resource.getRoutePaths() == null || resource.getRoutePaths().isEmpty()) {
      return false;
    }
    for (String routePath : resource.getRoutePaths()) {
      String normalized = normalizePath(routePath);
      if (normalized.isEmpty()) {
        continue;
      }
      if (path.equals(normalized)) {
        return true;
      }
      if (normalized.equals("/dashboard") && path.equals("/dashboard")) {
        return true;
      }
      if (!normalized.equals("/dashboard") && path.startsWith(normalized + "/")) {
        return true;
      }
    }
    return false;
  }

  public static int routeMatchScore(TutorialResource resource, String path) {
    if (resource.getRoutePaths() == null) {
      return 0;
    }
    int best = 0;
    for (String routePath : resource.getRoutePaths()) {
      String normalized = normalizePath(routePath);
      if (path.equals(normalized)) {
        best = Math.max(best, normalized.length() + 1000);
      } else if (path.startsWith(normalized + "/")) {
        best = Math.max(best, normalized.length());
      }
    }
    return best;
  }
}
