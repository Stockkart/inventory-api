package com.inventory.resource.service;

import com.inventory.common.exception.ValidationException;
import com.inventory.resource.rest.dto.request.CreateBrokerCourseUploadUrlRequest;
import com.inventory.resource.rest.dto.response.BrokerCourseUploadUrlResponse;
import com.inventory.resource.validation.BrokerCourseValidator;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

/**
 * Hands a platform admin a presigned PUT for one course file, so the browser uploads a video
 * straight to the course bucket (Cloudflare R2, or any S3-compatible store such as MinIO) and the
 * file never passes through this server. Signing is local: no call leaves the server here.
 *
 * <p>Optional: with any of {@code COURSE_MEDIA_R2_ENDPOINT}, {@code _BUCKET}, {@code
 * _ACCESS_KEY_ID}, {@code _SECRET_ACCESS_KEY} unset the upload answers 400 and admins paste URLs
 * instead. The key id and secret are never logged.
 */
@Slf4j
@Service
public class BrokerCourseMediaService {

  static final String NOT_CONFIGURED = "Course video storage is not configured";
  static final Duration UPLOAD_URL_LIFETIME = Duration.ofMinutes(15);
  static final String DEFAULT_KEY_PREFIX = "course/";
  static final String UPLOADS = "uploads/";
  private static final int MAX_NAME = 80;

  private final BrokerCourseValidator validator;
  private final String bucket;
  private final String keyPrefix;
  /** Null when storage is not configured. */
  private final S3Presigner presigner;

  public BrokerCourseMediaService(
      BrokerCourseValidator validator,
      @Value("${course.media.r2.endpoint:}") String endpoint,
      @Value("${course.media.r2.bucket:}") String bucket,
      @Value("${course.media.r2.access-key-id:}") String accessKeyId,
      @Value("${course.media.r2.secret-access-key:}") String secretAccessKey,
      @Value("${course.media.key-prefix:" + DEFAULT_KEY_PREFIX + "}") String keyPrefix) {
    this.validator = validator;
    this.bucket = trim(bucket);
    this.keyPrefix = keyPrefix(keyPrefix);
    this.presigner = presigner(trim(endpoint), this.bucket, trim(accessKeyId), trim(secretAccessKey));
  }

  public boolean isConfigured() {
    return presigner != null;
  }

  /**
   * A 15-minute PUT for {@code <key prefix>uploads/<uuid>/<sanitised file name>}. The public URL
   * is the media base URL plus the part of the key after the prefix, and passes the lesson check.
   */
  public BrokerCourseUploadUrlResponse createUploadUrl(CreateBrokerCourseUploadUrlRequest request) {
    validator.validateUpload(request);
    if (presigner == null) {
      throw new ValidationException(NOT_CONFIGURED);
    }
    String contentType = request.getContentType();
    String path = UPLOADS + UUID.randomUUID() + "/" + sanitiseFileName(request.getFileName(), contentType);
    String uploadUrl = presigner.presignPutObject(PutObjectPresignRequest.builder()
            .signatureDuration(UPLOAD_URL_LIFETIME)
            .putObjectRequest(PutObjectRequest.builder()
                .bucket(bucket)
                .key(keyPrefix + path)
                .contentType(contentType)
                .build())
            .build())
        .url()
        .toString();
    return BrokerCourseUploadUrlResponse.builder()
        .uploadUrl(uploadUrl)
        .publicUrl(validator.mediaBaseUrl() + path)
        .headers(Map.of("Content-Type", contentType))
        .build();
  }

  /**
   * The last path segment, lower-cased, with everything but {@code a-z 0-9 . _ -} turned into
   * '-', ending in a file ending that fits the content type. Never empty, never with "..".
   */
  static String sanitiseFileName(String fileName, String contentType) {
    List<String> endings = BrokerCourseValidator.UPLOAD_CONTENT_TYPES.get(contentType);
    String name = fileName == null ? "" : fileName.trim();
    name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
    name = name.toLowerCase(Locale.ROOT)
        .replaceAll("[^a-z0-9._-]+", "-")
        .replaceAll("\\.{2,}", ".")
        .replaceAll("-{2,}", "-");
    String ending = endings.get(0);
    for (String candidate : endings) {
      if (name.endsWith("." + candidate)) {
        ending = candidate;
        name = name.substring(0, name.length() - candidate.length() - 1);
        break;
      }
    }
    name = name.replaceAll("^[^a-z0-9]+", "").replaceAll("[^a-z0-9]+$", "");
    if (name.length() > MAX_NAME) {
      name = name.substring(0, MAX_NAME).replaceAll("[^a-z0-9]+$", "");
    }
    return (name.isEmpty() ? "file" : name) + "." + ending;
  }

  @PreDestroy
  void close() {
    if (presigner != null) {
      presigner.close();
    }
  }

  /** Null (not configured) unless all four settings are set and the endpoint is usable. */
  private static S3Presigner presigner(String endpoint, String bucket, String accessKeyId, String secretAccessKey) {
    List<String> missing = new ArrayList<>();
    if (endpoint.isEmpty()) {
      missing.add("COURSE_MEDIA_R2_ENDPOINT");
    }
    if (bucket.isEmpty()) {
      missing.add("COURSE_MEDIA_R2_BUCKET");
    }
    if (accessKeyId.isEmpty()) {
      missing.add("COURSE_MEDIA_R2_ACCESS_KEY_ID");
    }
    if (secretAccessKey.isEmpty()) {
      missing.add("COURSE_MEDIA_R2_SECRET_ACCESS_KEY");
    }
    if (missing.size() == 4) {
      log.info("Course video storage: not configured (uploads off, lesson URLs can still be pasted)");
      return null;
    }
    if (!missing.isEmpty()) {
      log.warn("Course video storage: not configured, {} missing", String.join(", ", missing));
      return null;
    }
    URI uri = endpointUri(endpoint);
    if (uri == null) {
      log.warn("Course video storage: not configured, COURSE_MEDIA_R2_ENDPOINT must be an https:// URL"
          + " (http:// is accepted only for 127.0.0.1 or localhost)");
      return null;
    }
    log.info("Course video storage: configured (bucket {})", bucket);
    // R2 and MinIO speak the S3 API at their own endpoint: region "auto", path-style addressing.
    return S3Presigner.builder()
        .endpointOverride(uri)
        .region(Region.of("auto"))
        .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
        .credentialsProvider(
            StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKeyId, secretAccessKey)))
        .build();
  }

  private static URI endpointUri(String endpoint) {
    URI uri;
    try {
      uri = URI.create(endpoint);
    } catch (IllegalArgumentException e) {
      return null;
    }
    if (uri.getHost() == null) {
      return null;
    }
    boolean https = "https".equalsIgnoreCase(uri.getScheme());
    boolean loopbackHttp = "http".equalsIgnoreCase(uri.getScheme())
        && ("127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost()));
    return https || loopbackHttp ? uri : null;
  }

  /** "course", "/course/" and "course/" all mean "course/"; blank means the default. */
  private static String keyPrefix(String value) {
    String prefix = trim(value);
    if (prefix.isEmpty()) {
      return DEFAULT_KEY_PREFIX;
    }
    prefix = prefix.replaceAll("^/+", "").replaceAll("/+$", "");
    if (!prefix.matches("[A-Za-z0-9][A-Za-z0-9/_.-]*") || prefix.contains("..") || prefix.contains("//")) {
      throw new IllegalStateException(
          "course.media.key-prefix (COURSE_MEDIA_KEY_PREFIX) must be a plain folder path like course/");
    }
    return prefix + "/";
  }

  private static String trim(String value) {
    return value == null ? "" : value.trim();
  }
}
