package com.inventory.ocr.provider.impl;

import com.inventory.ocr.prompt.InvoicePrompts;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inventory.ocr.constants.OcrConstants;
import com.inventory.ocr.dto.ParsedInventoryItem;
import com.inventory.ocr.preprocess.ImagePreprocessor;
import com.inventory.ocr.api.InvoicePricingLayout;
import com.inventory.ocr.provider.OcrProvider;
import com.inventory.ocr.util.OcrResponseJsonParser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Invoice parser using Google Gemini API with vision capabilities.
 * Sends image + layout-specific prompt, parses JSON response to {@link ParsedInventoryItem}.
 */
@Slf4j
public class GeminiOcrProvider implements OcrProvider {

  static final String BUSY_MESSAGE =
      "The bill reading service is busy right now. Please try again in a minute.";

  /** Waits before the second and third attempt when Gemini is overloaded. */
  private static final long[] RETRY_DELAYS_MS = {2_000, 5_000};

  private final String model;
  private final String apiUrl;
  private final RestClient restClient;
  private final ObjectMapper objectMapper;
  private final OcrResponseJsonParser jsonParser;
  private final ImagePreprocessor imagePreprocessor;
  private final String apiKey;

  public GeminiOcrProvider(String apiKey, String model, ImagePreprocessor imagePreprocessor) {
    this.apiKey = apiKey;
    this.model = model;
    this.apiUrl = OcrConstants.GEMINI_API_BASE_URL + model + ":generateContent";
    this.restClient = RestClient.builder()
        .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
        .build();
    this.objectMapper = new ObjectMapper();
    this.jsonParser = new OcrResponseJsonParser(this.objectMapper);
    this.imagePreprocessor = imagePreprocessor;
  }

  @Override
  public List<ParsedInventoryItem> parseInvoice(byte[] imageBytes, InvoicePricingLayout layout)
      throws IOException {
    InvoicePricingLayout resolved = InvoicePricingLayout.orDefault(layout);
    log.info("Gemini ({}) invoice parse layout={}, image size before preprocess: {} bytes",
        model, resolved, imageBytes.length);
    byte[] toSend = imagePreprocessor.preprocess(imageBytes);
    log.info("Image size after preprocess: {} bytes", toSend.length);

    String base64 = Base64.getEncoder().encodeToString(toSend);

    Map<String, Object> inlineData = new HashMap<>();
    inlineData.put("mime_type", "image/jpeg");
    inlineData.put("data", base64);

    List<Map<String, Object>> parts = List.of(
        Map.of("inline_data", inlineData),
        Map.of("text", InvoicePrompts.text(resolved))
    );

    Map<String, Object> generationConfig = new HashMap<>();
    generationConfig.put("temperature", OcrConstants.DEFAULT_TEMPERATURE);
    generationConfig.put("maxOutputTokens", OcrConstants.DEFAULT_MAX_OUTPUT_TOKENS_GEMINI);
    generationConfig.put("responseMimeType", "application/json");

    Map<String, Object> request = new HashMap<>();
    request.put("contents", List.of(Map.of("parts", parts)));
    request.put("generationConfig", generationConfig);

    String body = withRetry(() -> restClient.post()
        .uri(apiUrl + "?key=" + apiKey)
        .body(request)
        .retrieve()
        .body(String.class), RETRY_DELAYS_MS);

    log.debug("Gemini API response : {}", body);

    String text = extractOutputText(body);
    if (text == null || text.isBlank()) {
      log.warn("No output text from Gemini API");
      return List.of();
    }

    return jsonParser.parse(text);
  }

  /**
   * Repeats a call Gemini turned away for load (429 or 5xx), once per delay; when it is still turned
   * away, fails with a message fit to show the shop. Other errors pass through at once.
   */
  static <T> T withRetry(Supplier<T> call, long... delaysMs) {
    for (int attempt = 0; ; attempt++) {
      try {
        return call.get();
      } catch (RestClientResponseException e) {
        int status = e.getStatusCode().value();
        if (status != 429 && status < 500) {
          throw e;
        }
        if (attempt >= delaysMs.length) {
          throw new BaseException(ErrorCode.SERVICE_BUSY, BUSY_MESSAGE, e);
        }
        log.warn("Gemini answered {}, retry {} of {}", status, attempt + 1, delaysMs.length);
        try {
          Thread.sleep(delaysMs[attempt]);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          throw new BaseException(ErrorCode.SERVICE_BUSY, BUSY_MESSAGE, e);
        }
      }
    }
  }

  @Override
  public String getProviderName() {
    return "GEMINI_" + model.toUpperCase().replace("-", "_").replace(".", "_");
  }

  /**
   * Extracts the text content from Gemini API response.
   */
  private String extractOutputText(String responseBody) {
    try {
      JsonNode root = objectMapper.readTree(responseBody);
      JsonNode candidates = root.path("candidates");
      if (!candidates.isArray() || candidates.isEmpty()) {
        return null;
      }

      JsonNode firstCandidate = candidates.get(0);
      JsonNode content = firstCandidate.path("content");
      JsonNode parts = content.path("parts");

      if (!parts.isArray() || parts.isEmpty()) {
        return null;
      }

      for (JsonNode part : parts) {
        JsonNode textNode = part.path("text");
        if (textNode.isTextual()) {
          return textNode.asText();
        }
      }
    } catch (Exception e) {
      log.warn("Failed to extract output text from Gemini response: {}", e.getMessage());
    }
    return null;
  }
}
