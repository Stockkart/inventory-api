package com.inventory.resource.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.resource.domain.model.TutorialResource;
import com.inventory.resource.domain.repository.TutorialResourceRepository;
import com.inventory.resource.mapper.TutorialResourceMapper;
import com.inventory.resource.rest.dto.request.TutorialResourceActiveRequest;
import com.inventory.resource.rest.dto.request.UpsertTutorialResourceRequest;
import com.inventory.resource.rest.dto.request.UpsertTutorialResourceRequest.MediaRequest;
import com.inventory.resource.rest.dto.request.UpsertTutorialResourceRequest.SourceRequest;
import com.inventory.resource.rest.dto.response.AdminTutorialResourceResponse;
import com.inventory.resource.validation.TutorialResourceValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TutorialResourceAdminServiceTest {

  private static final String BASE = "https://media.stockkart.co.in/help/";
  private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

  @Mock private TutorialResourceRepository repository;

  private TutorialResourceAdminService service;

  @BeforeEach
  void setUp() {
    service = new TutorialResourceAdminService(repository, Mappers.getMapper(TutorialResourceMapper.class),
        new TutorialResourceValidator(BASE), Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static UpsertTutorialResourceRequest hosted() {
    return UpsertTutorialResourceRequest.builder()
        .title(" Product Entry ")
        .description("Stock in a vendor bill")
        .routePaths(List.of("/dashboard/product-entry"))
        .excludeVerticals(List.of("Cafe"))
        .sortOrder(1)
        .active(true)
        .isPublic(false)
        .media(MediaRequest.builder().provider("R2")
            .sources(List.of(
                SourceRequest.builder().url(BASE + "help-product-entry/v1/720.mp4").height(720).build(),
                SourceRequest.builder().url(BASE + "help-product-entry/v1/1080.mp4").height(1080).build()))
            .posterUrl(BASE + "help-product-entry/v1/poster.jpg")
            .durationSec(160).build())
        .build();
  }

  @Test
  void createsANewVideoWithTheAdminAsEditor() {
    when(repository.findByVideoKey("help-product-entry")).thenReturn(Optional.empty());
    when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

    AdminTutorialResourceResponse saved = service.upsert("help-product-entry", hosted(), "a1");

    assertThat(saved.getTitle()).isEqualTo("Product Entry");
    assertThat(saved.isActive()).isTrue();
    assertThat(saved.isPublic()).isFalse();
    assertThat(saved.getExcludeVerticals()).containsExactly("cafe");
    assertThat(saved.getMedia().getSources()).extracting(s -> s.getHeight()).containsExactly(1080, 720);
    assertThat(saved.getCreatedAt()).isEqualTo(NOW);
    assertThat(saved.getUpdatedAt()).isEqualTo(NOW);
    assertThat(saved.getUpdatedByAdminId()).isEqualTo("a1");
    assertThat(saved.getYoutubeUrl()).isNull();
  }

  @Test
  void anUpdateReplacesTheFieldsButKeepsCreatedAt() {
    Instant created = Instant.parse("2026-01-01T00:00:00Z");
    TutorialResource existing = TutorialResource.builder().id("x").videoKey("help-product-entry")
        .title("Old").youtubeUrl("https://youtu.be/dQw4w9WgXcQ").youtubeVideoId("dQw4w9WgXcQ")
        .createdAt(created).build();
    when(repository.findByVideoKey("help-product-entry")).thenReturn(Optional.of(existing));
    when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

    AdminTutorialResourceResponse saved = service.upsert("help-product-entry", hosted(), "a2");

    assertThat(saved.getId()).isEqualTo("x");
    assertThat(saved.getCreatedAt()).isEqualTo(created);
    assertThat(saved.getYoutubeUrl()).isNull();
    assertThat(saved.getYoutubeVideoId()).isNull();
    assertThat(saved.getMedia().getProvider()).isEqualTo("R2");
  }

  @Test
  void aYoutubeVideoIsStillAccepted() {
    when(repository.findByVideoKey("stockkart-overview")).thenReturn(Optional.empty());
    when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    UpsertTutorialResourceRequest youtube = UpsertTutorialResourceRequest.builder()
        .title("Overview").youtubeUrl("https://youtu.be/dQw4w9WgXcQ?si=tracking").isPublic(true).active(true).build();

    AdminTutorialResourceResponse saved = service.upsert("stockkart-overview", youtube, "a1");

    assertThat(saved.getYoutubeVideoId()).isEqualTo("dQw4w9WgXcQ");
    assertThat(saved.getYoutubeUrl()).isEqualTo("https://www.youtube.com/watch?v=dQw4w9WgXcQ");
    assertThat(saved.isPublic()).isTrue();
    assertThat(saved.getMedia()).isNull();
  }

  @Test
  void badInputIsRejectedBeforeAnyRead() {
    UpsertTutorialResourceRequest offSite = hosted();
    offSite.getMedia().getSources().get(0).setUrl("https://evil.example/help/x.mp4");
    assertThatThrownBy(() -> service.upsert("help-product-entry", offSite, "a1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("under " + BASE);

    UpsertTutorialResourceRequest traversal = hosted();
    traversal.getMedia().setPosterUrl(BASE + "../logos/secret.jpg");
    assertThatThrownBy(() -> service.upsert("help-product-entry", traversal, "a1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("posterUrl");

    UpsertTutorialResourceRequest badRoute = hosted();
    badRoute.setRoutePaths(List.of("/settings"));
    assertThatThrownBy(() -> service.upsert("help-product-entry", badRoute, "a1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("routePaths");

    assertThatThrownBy(() -> service.upsert("Bad_Key", hosted(), "a1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("videoKey");

    UpsertTutorialResourceRequest noVideo = hosted();
    noVideo.setMedia(null);
    assertThatThrownBy(() -> service.upsert("help-product-entry", noVideo, "a1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("media or a youtubeUrl");

    UpsertTutorialResourceRequest noTitle = hosted();
    noTitle.setTitle(" ");
    assertThatThrownBy(() -> service.upsert("help-product-entry", noTitle, "a1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("title");

    UpsertTutorialResourceRequest noPublicFlag = hosted();
    noPublicFlag.setIsPublic(null);
    assertThatThrownBy(() -> service.upsert("help-product-entry", noPublicFlag, "a1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("isPublic is required");

    UpsertTutorialResourceRequest noActiveFlag = hosted();
    noActiveFlag.setActive(null);
    assertThatThrownBy(() -> service.upsert("help-product-entry", noActiveFlag, "a1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("active is required");

    UpsertTutorialResourceRequest offSiteYoutube = hosted();
    offSiteYoutube.setMedia(null);
    offSiteYoutube.setYoutubeUrl("https://evil.example/?u=youtube.com/watch?v=dQw4w9WgXcQ");
    assertThatThrownBy(() -> service.upsert("help-product-entry", offSiteYoutube, "a1"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("youtubeUrl");

    for (String path : new String[] {"help-x/v1/%2e%2e/a.mp4", "Help-X/v1/1080.mp4", "help-x/v1/a.mp4?x=1",
        "help-x//v1/a.mp4", "help-x/v1/a.mov"}) {
      UpsertTutorialResourceRequest odd = hosted();
      odd.getMedia().getSources().get(0).setUrl(BASE + path);
      assertThatThrownBy(() -> service.upsert("help-product-entry", odd, "a1"))
          .as(path).isInstanceOf(ValidationException.class);
    }

    verify(repository, never()).findByVideoKey(any());
    verify(repository, never()).save(any());
  }

  @Test
  void setActiveSwitchesAVideoOff() {
    TutorialResource existing = TutorialResource.builder().videoKey("help-history").title("History").build();
    when(repository.findByVideoKey("help-history")).thenReturn(Optional.of(existing));
    when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

    AdminTutorialResourceResponse saved =
        service.setActive("help-history", new TutorialResourceActiveRequest(false), "a1");

    assertThat(saved.isActive()).isFalse();
    assertThat(saved.getUpdatedByAdminId()).isEqualTo("a1");
  }

  @Test
  void setActiveOnAMissingKeyIsNotFound() {
    when(repository.findByVideoKey("help-none")).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.setActive("help-none", new TutorialResourceActiveRequest(true), "a1"))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.setActive("help-none", new TutorialResourceActiveRequest(null), "a1"))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void theAdminViewSerialisesIsPublicUnderThatName() throws Exception {
    ObjectMapper json = JsonMapper.builder().findAndAddModules().build();
    String body = json.writeValueAsString(AdminTutorialResourceResponse.builder().videoKey("k").isPublic(true).build());
    assertThat(body).contains("\"isPublic\":true").doesNotContain("\"public\"");
  }

  @Test
  void theMediaBaseMustBeHttpsAndEndInASlash() {
    assertThatThrownBy(() -> new TutorialResourceValidator("http://media.stockkart.co.in/help/"))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new TutorialResourceValidator("https://media.stockkart.co.in/help"))
        .isInstanceOf(IllegalStateException.class);
  }
}
