package com.inventory.resource.mapper;

import com.inventory.resource.domain.model.TutorialResource;
import com.inventory.resource.rest.dto.response.AdminTutorialResourceResponse;
import com.inventory.resource.rest.dto.response.TutorialResourceResponse;
import com.inventory.resource.utils.ResourceRouteUtils;
import java.util.Comparator;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface TutorialResourceMapper {

  @Mapping(
      target = "youtubeVideoId",
      expression =
          "java(com.inventory.resource.utils.YoutubeUrlUtils.resolveVideoId(resource))")
  TutorialResourceResponse toResponse(TutorialResource resource);

  List<TutorialResourceResponse> toResponseList(List<TutorialResource> resources);

  TutorialResourceResponse.MediaResponse toMediaResponse(TutorialResource.Media media);

  @Mapping(
      target = "youtubeVideoId",
      expression =
          "java(com.inventory.resource.utils.YoutubeUrlUtils.resolveVideoId(resource))")
  // Lombok names a boolean isPublic's getter isPublic() but its builder method isPublic(..),
  // so MapStruct sees "public" on one side and "isPublic" on the other.
  @Mapping(target = "isPublic", expression = "java(resource.isPublic())")
  AdminTutorialResourceResponse toAdminResponse(TutorialResource resource);

  List<AdminTutorialResourceResponse> toAdminResponseList(List<TutorialResource> resources);

  /**
   * Videos for a dashboard route and shop vertical, best route match first, then sort order.
   * Hosted-only videos are left out unless {@code clientPlaysHosted}.
   */
  default List<TutorialResourceResponse> toResponseListForRoute(
      List<TutorialResource> resources, String rawPath, String vertical, boolean clientPlaysHosted) {
    if (resources == null || resources.isEmpty()) {
      return List.of();
    }
    String path = ResourceRouteUtils.normalizePath(rawPath);
    return resources.stream()
        .filter(resource -> ResourceRouteUtils.matchesRoute(resource, path))
        .filter(resource -> ResourceRouteUtils.appliesToVertical(resource, vertical))
        .filter(resource -> ResourceRouteUtils.playableBy(resource, clientPlaysHosted))
        .sorted(
            Comparator.comparingInt(
                    (TutorialResource r) -> ResourceRouteUtils.routeMatchScore(r, path))
                .reversed()
                .thenComparingInt(TutorialResource::getSortOrder)
                .thenComparing(TutorialResource::getTitle, String.CASE_INSENSITIVE_ORDER))
        .map(this::toResponse)
        .toList();
  }

  default List<TutorialResourceResponse> toResponseListForRoute(
      List<TutorialResource> resources, String rawPath) {
    return toResponseListForRoute(resources, rawPath, null, false);
  }
}
