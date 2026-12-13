package com.inventory.resource.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.resource.domain.model.TutorialResource;
import com.inventory.resource.domain.repository.TutorialResourceRepository;
import com.inventory.resource.mapper.TutorialResourceMapper;
import com.inventory.resource.rest.dto.response.TutorialResourceResponse;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TutorialResourceServiceTest {

  @Mock private TutorialResourceRepository repository;
  @Mock private MetricsWrapper metrics;

  private TutorialResourceService service;

  @BeforeEach
  void setUp() {
    service = new TutorialResourceService(repository, Mappers.getMapper(TutorialResourceMapper.class), metrics);
  }

  private static TutorialResource video(String key, String title, int sort, String... routes) {
    return TutorialResource.builder().videoKey(key).title(title).sortOrder(sort)
        .youtubeUrl("https://youtu.be/dQw4w9WgXcQ").routePaths(List.of(routes)).build();
  }

  @Test
  void aPublicKeyIsServedWithoutSigningIn() {
    TutorialResource demo = video("stockkart-overview", "Overview", 0);
    demo.setPublic(true);
    when(repository.findByVideoKeyAndActiveTrue("stockkart-overview")).thenReturn(Optional.of(demo));

    TutorialResourceResponse response = service.getByVideoKey("stockkart-overview");

    assertThat(response.getVideoKey()).isEqualTo("stockkart-overview");
    assertThat(response.getYoutubeVideoId()).isEqualTo("dQw4w9WgXcQ");
  }

  @Test
  void aKeyThatIsNotPublicAnswersLikeAMissingKey() {
    when(repository.findByVideoKeyAndActiveTrue("help-scan-sell"))
        .thenReturn(Optional.of(video("help-scan-sell", "Scan", 0)));

    assertThatThrownBy(() -> service.getByVideoKey("help-scan-sell"))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void aMissingOrInactiveKeyIsNotFound() {
    when(repository.findByVideoKeyAndActiveTrue("nope")).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.getByVideoKey("nope")).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void routeVideosAreFilteredByVerticalAndSortedBestMatchFirst() {
    TutorialResource history = video("help-history", "History", 0, "/dashboard/history");
    TutorialResource entry = video("help-product-entry", "Product Entry", 5, "/dashboard/product-entry");
    entry.setExcludeVerticals(List.of("cafe"));
    TutorialResource entryExtra = video("help-entry-columns", "Columns", 1, "/dashboard/product-entry");
    TutorialResource broad = video("help-products", "Products", 0, "/dashboard");
    when(repository.findByActiveTrueOrderBySortOrderAscTitleAsc())
        .thenReturn(List.of(history, entry, entryExtra, broad));

    assertThat(service.listForRoute("/dashboard/product-entry/", "grocery", true))
        .extracting(TutorialResourceResponse::getVideoKey)
        .containsExactly("help-entry-columns", "help-product-entry");
    assertThat(service.listForRoute("/dashboard/product-entry", "cafe", true))
        .extracting(TutorialResourceResponse::getVideoKey)
        .containsExactly("help-entry-columns");
    assertThat(service.listForRoute("/dashboard/product-entry"))
        .extracting(TutorialResourceResponse::getVideoKey)
        .containsExactly("help-entry-columns", "help-product-entry");
  }

  @Test
  void clientsThatCannotPlayHostedMediaOnlyGetYoutubeVideos() {
    TutorialResource hostedOnly = TutorialResource.builder().videoKey("help-scan-sell").title("Scan")
        .routePaths(List.of("/dashboard/scan-sell"))
        .media(TutorialResource.Media.builder().provider("R2").build()).build();
    TutorialResource youtube = video("old-scan", "Old scan", 1, "/dashboard/scan-sell");
    when(repository.findByActiveTrueOrderBySortOrderAscTitleAsc()).thenReturn(List.of(hostedOnly, youtube));

    assertThat(service.listForRoute("/dashboard/scan-sell", "grocery", false))
        .extracting(TutorialResourceResponse::getVideoKey).containsExactly("old-scan");
    assertThat(service.listForRoute("/dashboard/scan-sell", "grocery", true))
        .extracting(TutorialResourceResponse::getVideoKey).containsExactly("help-scan-sell", "old-scan");
  }

  @Test
  void hostedMediaIsMappedToTheResponse() {
    TutorialResource hosted = TutorialResource.builder().videoKey("help-scan-sell").title("Scan")
        .routePaths(List.of("/dashboard/scan-sell"))
        .media(TutorialResource.Media.builder().provider("R2")
            .sources(List.of(
                TutorialResource.Source.builder().url("https://media.stockkart.co.in/help/help-scan-sell/v1/1080.mp4").height(1080).build(),
                TutorialResource.Source.builder().url("https://media.stockkart.co.in/help/help-scan-sell/v1/720.mp4").height(720).build()))
            .posterUrl("https://media.stockkart.co.in/help/help-scan-sell/v1/poster.jpg")
            .durationSec(150).build())
        .build();
    when(repository.findByActiveTrueOrderBySortOrderAscTitleAsc()).thenReturn(List.of(hosted));

    TutorialResourceResponse response = service.listForRoute("/dashboard/scan-sell", null, true).get(0);

    assertThat(response.getYoutubeVideoId()).isNull();
    assertThat(response.getMedia().getProvider()).isEqualTo("R2");
    assertThat(response.getMedia().getDurationSec()).isEqualTo(150);
    assertThat(response.getMedia().getSources())
        .extracting(TutorialResourceResponse.SourceResponse::getHeight)
        .containsExactly(1080, 720);
    assertThat(response.getMedia().getPosterUrl()).endsWith("/poster.jpg");
  }
}
