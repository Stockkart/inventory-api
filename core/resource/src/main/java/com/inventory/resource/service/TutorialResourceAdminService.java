package com.inventory.resource.service;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.resource.domain.model.TutorialResource;
import com.inventory.resource.domain.repository.TutorialResourceRepository;
import com.inventory.resource.mapper.TutorialResourceMapper;
import com.inventory.resource.rest.dto.request.TutorialResourceActiveRequest;
import com.inventory.resource.rest.dto.request.UpsertTutorialResourceRequest;
import com.inventory.resource.rest.dto.response.AdminTutorialResourceResponse;
import com.inventory.resource.utils.ResourceRouteUtils;
import com.inventory.resource.utils.YoutubeUrlUtils;
import com.inventory.resource.validation.TutorialResourceValidator;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Platform-admin management of help videos ({@code /api/v1/admin/resources}). */
@Slf4j
@Service
public class TutorialResourceAdminService {

  private final TutorialResourceRepository repository;
  private final TutorialResourceMapper mapper;
  private final TutorialResourceValidator validator;
  private final Clock clock;

  @Autowired
  public TutorialResourceAdminService(
      TutorialResourceRepository repository,
      TutorialResourceMapper mapper,
      TutorialResourceValidator validator) {
    this(repository, mapper, validator, Clock.systemUTC());
  }

  TutorialResourceAdminService(
      TutorialResourceRepository repository,
      TutorialResourceMapper mapper,
      TutorialResourceValidator validator,
      Clock clock) {
    this.repository = repository;
    this.mapper = mapper;
    this.validator = validator;
    this.clock = clock;
  }

  /** Every video, active or not, by sort order then key. */
  public List<AdminTutorialResourceResponse> listAll() {
    List<TutorialResource> all = new ArrayList<>(repository.findAll());
    all.sort(Comparator.comparingInt(TutorialResource::getSortOrder)
        .thenComparing(r -> r.getVideoKey() == null ? "" : r.getVideoKey()));
    return mapper.toAdminResponseList(all);
  }

  /** Creates the video or replaces every field of the existing one; {@code createdAt} survives. */
  public AdminTutorialResourceResponse upsert(
      String videoKey, UpsertTutorialResourceRequest request, String adminId) {
    validator.validateUpsert(videoKey, request);
    Instant now = clock.instant();
    TutorialResource resource =
        repository.findByVideoKey(videoKey).orElseGet(() -> TutorialResource.builder()
            .videoKey(videoKey)
            .createdAt(now)
            .build());

    resource.setTitle(request.getTitle().trim());
    resource.setDescription(blankToNull(request.getDescription()));
    // Stored rebuilt from the id, so the link shown to users is always youtube.com.
    String youtubeId = blankToNull(request.getYoutubeUrl()) == null
        ? null : YoutubeUrlUtils.extractVideoId(request.getYoutubeUrl());
    resource.setYoutubeVideoId(youtubeId);
    resource.setYoutubeUrl(youtubeId == null ? null : "https://www.youtube.com/watch?v=" + youtubeId);
    resource.setMedia(toMedia(request.getMedia()));
    resource.setRoutePaths(distinct(request.getRoutePaths(), false));
    resource.setExcludeVerticals(distinct(request.getExcludeVerticals(), true));
    resource.setSortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder());
    resource.setActive(request.getActive());
    resource.setPublic(request.getIsPublic());
    if (resource.getCreatedAt() == null) {
      resource.setCreatedAt(now);
    }
    resource.setUpdatedAt(now);
    resource.setUpdatedByAdminId(adminId);

    TutorialResource saved = repository.save(resource);
    log.info("[help-video] {} saved by admin {} (active={}, public={})",
        videoKey, adminId, saved.isActive(), saved.isPublic());
    return mapper.toAdminResponse(saved);
  }

  public AdminTutorialResourceResponse setActive(
      String videoKey, TutorialResourceActiveRequest request, String adminId) {
    validator.validateKey(videoKey);
    if (request == null || request.getActive() == null) {
      throw new ValidationException("active is required");
    }
    TutorialResource resource = repository.findByVideoKey(videoKey)
        .orElseThrow(() -> new ResourceNotFoundException("Tutorial resource", "videoKey", videoKey));
    resource.setActive(request.getActive());
    resource.setUpdatedAt(clock.instant());
    resource.setUpdatedByAdminId(adminId);
    TutorialResource saved = repository.save(resource);
    log.info("[help-video] {} set active={} by admin {}", videoKey, saved.isActive(), adminId);
    return mapper.toAdminResponse(saved);
  }

  private static TutorialResource.Media toMedia(UpsertTutorialResourceRequest.MediaRequest media) {
    if (media == null) {
      return null;
    }
    List<TutorialResource.Source> sources = media.getSources().stream()
        .map(s -> TutorialResource.Source.builder().url(s.getUrl()).height(s.getHeight()).build())
        .sorted(Comparator.comparing(TutorialResource.Source::getHeight).reversed())
        .toList();
    return TutorialResource.Media.builder()
        .provider(media.getProvider())
        .sources(new ArrayList<>(sources))
        .posterUrl(media.getPosterUrl())
        .durationSec(media.getDurationSec())
        .build();
  }

  private static List<String> distinct(List<String> values, boolean vertical) {
    if (values == null) {
      return new ArrayList<>();
    }
    LinkedHashSet<String> out = new LinkedHashSet<>();
    for (String v : values) {
      out.add(vertical ? ResourceRouteUtils.normalizeVertical(v) : ResourceRouteUtils.normalizePath(v));
    }
    return new ArrayList<>(out);
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }
}
