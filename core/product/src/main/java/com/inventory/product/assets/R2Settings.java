package com.inventory.product.assets;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * Where and how to reach the Cloudflare R2 bucket, read from {@code r2.*} (env {@code R2_*}).
 * Building one checks that all four values are set, so a half-configured R2 stops the application
 * at startup instead of failing on the first upload. The message names the missing settings and
 * never contains a value; {@link #toString()} leaves the key id and secret out.
 *
 * @param endpoint the account's S3 endpoint, e.g. {@code https://<account>.r2.cloudflarestorage.com}
 * @param accessKeyId R2 API token key id (secret)
 * @param secretAccessKey R2 API token secret (secret)
 * @param bucket the private bucket
 */
public record R2Settings(String endpoint, String accessKeyId, String secretAccessKey, String bucket) {

  public R2Settings {
    List<String> missing = new ArrayList<>();
    if (isBlank(endpoint)) {
      missing.add("R2_ENDPOINT");
    }
    if (isBlank(accessKeyId)) {
      missing.add("R2_ACCESS_KEY_ID");
    }
    if (isBlank(secretAccessKey)) {
      missing.add("R2_SECRET_ACCESS_KEY");
    }
    if (isBlank(bucket)) {
      missing.add("R2_BUCKET");
    }
    if (!missing.isEmpty()) {
      throw new IllegalStateException(
          "assets.store=r2 needs " + String.join(", ", missing)
              + " to be set (or set ASSETS_STORE=database)");
    }
    endpoint = endpoint.trim();
    accessKeyId = accessKeyId.trim();
    secretAccessKey = secretAccessKey.trim();
    bucket = bucket.trim();
    URI uri;
    try {
      uri = URI.create(endpoint);
    } catch (IllegalArgumentException e) {
      uri = null;
    }
    boolean https = uri != null && uri.getHost() != null && "https".equalsIgnoreCase(uri.getScheme());
    if (!https && !isLoopbackHttp(uri)) {
      throw new IllegalStateException(
          "R2_ENDPOINT must be an https:// URL (http:// is accepted only for 127.0.0.1 or localhost)");
    }
  }

  /** The endpoint as a URI (checked at construction). */
  public URI endpointUri() {
    return URI.create(endpoint);
  }

  @Override
  public String toString() {
    return "R2Settings[endpoint=" + endpoint + ", bucket=" + bucket + ", credentials=<hidden>]";
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private static boolean isLoopbackHttp(URI uri) {
    return uri != null
        && "http".equalsIgnoreCase(uri.getScheme())
        && ("127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost()));
  }
}
