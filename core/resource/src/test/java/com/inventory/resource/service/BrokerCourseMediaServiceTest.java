package com.inventory.resource.service;

import static com.inventory.resource.service.BrokerCourseTestFixtures.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.ValidationException;
import com.inventory.resource.rest.dto.request.CreateBrokerCourseUploadUrlRequest;
import com.inventory.resource.rest.dto.response.BrokerCourseUploadUrlResponse;
import com.inventory.resource.validation.BrokerCourseValidator;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BrokerCourseMediaServiceTest {

  private static final String ENDPOINT = "https://account-id.r2.cloudflarestorage.com";
  private static final String KEY_ID = "test-key-id";
  private static final String KEY_SECRET = "test-key-secret";
  private static final String UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

  private final BrokerCourseValidator validator = new BrokerCourseValidator(BASE);

  private BrokerCourseMediaService configured() {
    return new BrokerCourseMediaService(validator, ENDPOINT, "course-media", KEY_ID, KEY_SECRET, "course/");
  }

  private static CreateBrokerCourseUploadUrlRequest mp4(String fileName) {
    return new CreateBrokerCourseUploadUrlRequest(fileName, "video/mp4");
  }

  @Test
  void aConfiguredStoreGivesAPresignedPutAndThePublicUrl() {
    BrokerCourseUploadUrlResponse response = configured().createUploadUrl(mp4("Intro Video (Final).MP4"));

    assertThat(response.getPublicUrl()).matches("\\Q" + BASE + "\\Euploads/" + UUID + "/intro-video-final\\.mp4");
    assertThat(validator.isCourseMedia(response.getPublicUrl())).isTrue();
    String path = response.getPublicUrl().substring(BASE.length());
    URI upload = URI.create(response.getUploadUrl());
    assertThat(upload.getScheme()).isEqualTo("https");
    assertThat(upload.getHost()).isEqualTo("account-id.r2.cloudflarestorage.com");
    // path-style: the bucket is the first path segment, then the key under the prefix
    assertThat(upload.getPath()).isEqualTo("/course-media/course/" + path);
    assertThat(upload.getQuery()).contains("X-Amz-Expires=900").contains("X-Amz-Signature=")
        .contains("X-Amz-Algorithm=AWS4-HMAC-SHA256").contains("/auto/s3/aws4_request");
    assertThat(upload.getQuery()).contains("X-Amz-SignedHeaders=content-type");
    assertThat(response.getUploadUrl()).contains(KEY_ID).doesNotContain(KEY_SECRET);
    assertThat(response.getHeaders()).isEqualTo(Map.of("Content-Type", "video/mp4"));
  }

  @Test
  void everyUploadGetsItsOwnFolder() {
    BrokerCourseMediaService service = configured();

    assertThat(service.createUploadUrl(mp4("a.mp4")).getPublicUrl())
        .isNotEqualTo(service.createUploadUrl(mp4("a.mp4")).getPublicUrl());
  }

  @Test
  void aPosterUploadSignsItsOwnContentType() {
    BrokerCourseUploadUrlResponse response = configured()
        .createUploadUrl(new CreateBrokerCourseUploadUrlRequest("Poster.PNG", "image/png"));

    assertThat(response.getPublicUrl()).endsWith("/poster.png");
    assertThat(response.getHeaders()).isEqualTo(Map.of("Content-Type", "image/png"));
  }

  @Test
  void aLocalMinioEndpointAndAnotherPrefixWork() {
    BrokerCourseValidator local = new BrokerCourseValidator("http://localhost:9000/media/training/");
    BrokerCourseMediaService service = new BrokerCourseMediaService(
        local, " http://localhost:9000 ", " media ", KEY_ID, KEY_SECRET, "/training");

    BrokerCourseUploadUrlResponse response = service.createUploadUrl(mp4("a.mp4"));

    assertThat(service.isConfigured()).isTrue();
    assertThat(response.getUploadUrl()).startsWith("http://localhost:9000/media/training/uploads/");
    assertThat(response.getPublicUrl()).startsWith("http://localhost:9000/media/training/uploads/");
    assertThat(local.isCourseMedia(response.getPublicUrl())).isTrue();
  }

  @Test
  void withoutStorageSettingsTheUploadIsRefusedWithAClearMessage() {
    BrokerCourseMediaService service = new BrokerCourseMediaService(validator, "", "", "", "", "");

    assertThat(service.isConfigured()).isFalse();
    assertThatThrownBy(() -> service.createUploadUrl(mp4("a.mp4")))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Course video storage is not configured");
  }

  @Test
  void anySettingMissingMeansNotConfigured() {
    List<String[]> partial = List.of(
        new String[] {"", "course-media", KEY_ID, KEY_SECRET},
        new String[] {ENDPOINT, " ", KEY_ID, KEY_SECRET},
        new String[] {ENDPOINT, "course-media", null, KEY_SECRET},
        new String[] {ENDPOINT, "course-media", KEY_ID, ""},
        // not https and not this machine: refused rather than signing for it
        new String[] {"http://minio.internal:9000", "course-media", KEY_ID, KEY_SECRET},
        new String[] {"not a url", "course-media", KEY_ID, KEY_SECRET});

    for (String[] s : partial) {
      BrokerCourseMediaService service = new BrokerCourseMediaService(validator, s[0], s[1], s[2], s[3], null);
      assertThat(service.isConfigured()).isFalse();
      assertThatThrownBy(() -> service.createUploadUrl(mp4("a.mp4")))
          .isInstanceOf(ValidationException.class)
          .hasMessage("Course video storage is not configured");
    }
  }

  @Test
  void aBadRequestIsRefusedBeforeTheStorageCheck() {
    BrokerCourseMediaService service = new BrokerCourseMediaService(validator, "", "", "", "", "");

    assertThatThrownBy(() -> service.createUploadUrl(new CreateBrokerCourseUploadUrlRequest("a.exe", "text/html")))
        .isInstanceOf(ValidationException.class).hasMessageContaining("contentType");
    assertThatThrownBy(() -> configured().createUploadUrl(mp4(" ")))
        .isInstanceOf(ValidationException.class).hasMessageContaining("fileName");
  }

  @Test
  void anOddKeyPrefixStopsTheApplication() {
    for (String prefix : List.of("../other", "a//b", "a b", "?x")) {
      assertThatThrownBy(() -> new BrokerCourseMediaService(validator, "", "", "", "", prefix))
          .isInstanceOf(IllegalStateException.class).hasMessageContaining("COURSE_MEDIA_KEY_PREFIX");
    }
  }

  @Test
  void fileNamesAreLowercasedAndReducedToPlainCharacters() {
    assertThat(BrokerCourseMediaService.sanitiseFileName("Intro Video (Final).MP4", "video/mp4"))
        .isEqualTo("intro-video-final.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("  lesson_01-v2.mp4 ", "video/mp4"))
        .isEqualTo("lesson_01-v2.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("C:\\Users\\me\\Videos\\Demo.mp4", "video/mp4"))
        .isEqualTo("demo.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("../../etc/passwd", "video/mp4"))
        .isEqualTo("passwd.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("a/../b/..", "video/mp4")).isEqualTo("file.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("..hidden..name..mp4", "video/mp4"))
        .isEqualTo("hidden.name.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("बिक्री वीडियो.mp4", "video/mp4")).isEqualTo("file.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("a?b#c%2e%2e&d=1.mp4", "video/mp4"))
        .isEqualTo("a-b-c-2e-2e-d-1.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("x".repeat(200) + ".mp4", "video/mp4"))
        .isEqualTo("x".repeat(80) + ".mp4");
  }

  @Test
  void theFileEndingFollowsTheContentType() {
    assertThat(BrokerCourseMediaService.sanitiseFileName("clip.mov", "video/mp4")).isEqualTo("clip.mov.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("clip", "video/mp4")).isEqualTo("clip.mp4");
    assertThat(BrokerCourseMediaService.sanitiseFileName("page.html", "image/png")).isEqualTo("page.html.png");
    assertThat(BrokerCourseMediaService.sanitiseFileName("Photo.JPEG", "image/jpeg")).isEqualTo("photo.jpeg");
    assertThat(BrokerCourseMediaService.sanitiseFileName("photo.jpg", "image/jpeg")).isEqualTo("photo.jpg");
    assertThat(BrokerCourseMediaService.sanitiseFileName("photo.png", "image/jpeg")).isEqualTo("photo.png.jpg");
    assertThat(BrokerCourseMediaService.sanitiseFileName("p.webp", "image/webp")).isEqualTo("p.webp");
    assertThat(BrokerCourseMediaService.sanitiseFileName(".mp4", "video/mp4")).isEqualTo("file.mp4");
  }

  @Test
  void everySanitisedNamePassesTheLessonMediaCheck() {
    for (String name : List.of("Intro Video (Final).MP4", "../../etc/passwd", "बिक्री.mp4", "a..b//c.mp4",
        "-_-.mp4", "UPPER_case-Mixed.Name.mp4", "%00.mp4", "a\nb.mp4")) {
      String safe = BrokerCourseMediaService.sanitiseFileName(name, "video/mp4");
      assertThat(safe).matches("[a-z0-9][a-z0-9._-]*\\.mp4").doesNotContain("..");
      assertThat(validator.isCourseMedia(BASE + "uploads/u/" + safe)).isTrue();
    }
  }
}
