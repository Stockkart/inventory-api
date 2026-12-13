package com.inventory.resource.service;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.resource.domain.model.TutorialResource;
import com.inventory.resource.domain.repository.TutorialResourceRepository;
import com.inventory.resource.mapper.TutorialResourceMapper;
import com.inventory.resource.rest.dto.response.TutorialResourceResponse;
import com.inventory.resource.utils.constants.ResourceMetricsConstants;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class TutorialResourceService {

  private final TutorialResourceRepository tutorialResourceRepository;
  private final TutorialResourceMapper tutorialResourceMapper;
  private final MetricsWrapper metrics;

  /**
   * A video by key for anyone, signed in or not (the landing page "Watch Demo"). Only active
   * videos marked {@code isPublic} are returned; every other key answers 404, the same as a key
   * that does not exist, so the endpoint does not reveal which keys are in use.
   */
  public TutorialResourceResponse getByVideoKey(String videoKey) {
    TutorialResource resource =
        tutorialResourceRepository
            .findByVideoKeyAndActiveTrue(videoKey)
            .filter(TutorialResource::isPublic)
            .orElseThrow(
                () -> new ResourceNotFoundException("Tutorial resource", "videoKey", videoKey));
    metrics.record(
        ResourceMetricsConstants.TUTORIAL_VIEWS_TOTAL,
        1,
        "module",
        ResourceMetricsConstants.MODULE);
    return tutorialResourceMapper.toResponse(resource);
  }

  public List<TutorialResourceResponse> listActive() {
    return tutorialResourceMapper.toResponseList(
        tutorialResourceRepository.findByActiveTrueOrderBySortOrderAscTitleAsc());
  }

  /**
   * Videos for a dashboard page. {@code vertical} (e.g. {@code cafe}) hides excluded ones;
   * hosted-only videos are returned only to clients that can play them ({@code clientPlaysHosted}).
   */
  public List<TutorialResourceResponse> listForRoute(
      String rawPath, String vertical, boolean clientPlaysHosted) {
    return tutorialResourceMapper.toResponseListForRoute(
        tutorialResourceRepository.findByActiveTrueOrderBySortOrderAscTitleAsc(),
        rawPath, vertical, clientPlaysHosted);
  }

  public List<TutorialResourceResponse> listForRoute(String rawPath) {
    return listForRoute(rawPath, null, false);
  }
}
