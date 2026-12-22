package com.inventory.product.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.ParsedInventoryResult;
import com.inventory.product.domain.model.UploadToken;
import com.inventory.product.domain.repository.ParsedInventoryResultRepository;
import com.inventory.product.domain.repository.UploadTokenRepository;
import com.inventory.product.rest.dto.response.CreateUploadTokenResponse;
import com.inventory.product.rest.dto.response.ParsedInventoryListResponse;
import com.inventory.product.rest.dto.response.TokenValidationResponse;
import com.inventory.product.rest.dto.response.UploadStatusResponse;
import com.inventory.product.mapper.ParsedInventoryMapper;
import com.inventory.product.mapper.UploadTokenMapper;
import com.inventory.product.utils.UploadTokenUtil;
import com.inventory.product.validation.UploadTokenValidator;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.utils.constants.ProductMetricsConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Slf4j
@Service
@Transactional
public class QRUploadService {

  static final String READ_FAILED_MESSAGE =
      "Could not read the invoice. Please retake a clear photo and try again.";

  @Autowired
  private UploadTokenRepository uploadTokenRepository;

  @Autowired
  private ParsedInventoryResultRepository parsedInventoryResultRepository;

  @Autowired
  private InventoryService inventoryService;

  @Autowired
  private UploadTokenValidator uploadTokenValidator;

  @Autowired
  private UploadTokenMapper uploadTokenMapper;

  @Autowired
  private ParsedInventoryMapper parsedInventoryMapper;

  @Autowired
  private UploadTokenUtil uploadTokenUtil;

  @Autowired
  @Qualifier("ocrTaskExecutor")
  private Executor ocrTaskExecutor;

  @Autowired
  private MetricsWrapper metrics;

  /**
   * Create upload token for QR code pairing.
   * 
   * @param userId the user ID
   * @param shopId the shop ID
   * @return create upload token response
   */
  public CreateUploadTokenResponse createUploadToken(String userId, String shopId) {
    uploadTokenValidator.validateUserIdAndShopId(userId, shopId);

    log.info("Creating upload token for user: {}, shop: {}", userId, shopId);

    String token = uploadTokenUtil.generateToken();
    Instant expiresAt = uploadTokenUtil.calculateExpiryTime();

    UploadToken uploadToken = uploadTokenMapper.toEntity(token, userId, shopId, expiresAt);
    uploadToken = uploadTokenRepository.save(uploadToken);
    String uploadUrl = uploadTokenUtil.generateUploadUrl(token);

    CreateUploadTokenResponse response = uploadTokenMapper.toCreateUploadTokenResponse(uploadToken, uploadUrl);
    log.info("Created upload token: {} with URL: {}", token, uploadUrl);

    metrics.record(
        ProductMetricsConstants.QR_TOKENS_TOTAL,
        1,
        "module",
        ProductMetricsConstants.MODULE,
        "operation",
        "create");
    return response;
  }

  /**
   * Validate upload token and return validation response.
   * 
   * @param token the token to validate
   * @return token validation response
   */
  @Transactional(readOnly = true)
  public TokenValidationResponse validateToken(String token) {
    uploadTokenValidator.validateToken(token);

    UploadToken uploadToken = uploadTokenUtil.getTokenWithoutValidation(token, uploadTokenRepository);

    if (uploadToken == null) {
      return uploadTokenMapper.toInvalidTokenResponse(token, "Invalid upload token");
    }

    if (uploadTokenUtil.isExpired(uploadToken.getExpiresAt())) {
      if (uploadToken.getStatus() != UploadToken.UploadStatus.EXPIRED) {
        updateTokenStatus(token, UploadToken.UploadStatus.EXPIRED);
        uploadToken.setStatus(UploadToken.UploadStatus.EXPIRED);
      }
    }

    TokenValidationResponse response = uploadTokenMapper.toTokenValidationResponse(uploadToken);
    String errorMsg = uploadTokenUtil.isExpired(uploadToken.getExpiresAt()) ? "Upload token has expired"
        : uploadToken.getStatus() == UploadToken.UploadStatus.FAILED ? failureMessage(uploadToken) : null;
    uploadTokenMapper.setErrorMessage(response, errorMsg);
    return response;
  }

  /**
   * Upload and process a single image asynchronously.
   */
  public void uploadAndProcessImage(String token, MultipartFile image) {
    uploadAndProcessImages(token, java.util.List.of(image));
  }

  /**
   * Upload and process one or more invoice images (multi-page) asynchronously.
   */
  public void uploadAndProcessImages(String token, java.util.List<MultipartFile> images) {
    UploadToken uploadToken = validateAndGetToken(token);
    uploadTokenValidator.validateInvoiceImageBatch(images);

    java.util.List<byte[]> imageBytesList = new java.util.ArrayList<>();
    try {
      for (MultipartFile image : images) {
        byte[] bytes = image.getBytes();
        if (bytes == null || bytes.length == 0) {
          markTokenFailed(token, "Image file is empty");
          throw new ValidationException("Image file is empty");
        }
        imageBytesList.add(bytes);
      }
    } catch (ValidationException e) {
      throw e;
    } catch (Exception e) {
      log.error("Error reading image file(s) for token: {}", token, e);
      markTokenFailed(token, READ_FAILED_MESSAGE);
      throw new ValidationException("Error reading image file: " + e.getMessage());
    }

    updateTokenStatus(token, UploadToken.UploadStatus.UPLOADING);
    updateTokenStatus(token, UploadToken.UploadStatus.PROCESSING);

    final java.util.List<byte[]> finalBytes = imageBytesList;
    final int imageCount = imageBytesList.size();

    CompletableFuture.runAsync(() -> {
      try {
        log.info("Processing {} uploaded image(s) for token: {}", imageCount, token);

        ParsedInventoryListResponse parsedResult =
            inventoryService.parseInvoiceImagesFromBytes(finalBytes, uploadToken.getShopId());

        ParsedInventoryResult result = parsedInventoryMapper.toParsedInventoryResult(
            uploadToken.getId(),
            uploadToken.getUserId(),
            uploadToken.getShopId(),
            parsedResult.getItems());

        result = parsedInventoryResultRepository.save(result);
        markTokenCompleted(token, result.getId());

        log.info("Successfully processed {} image(s) for token: {}, parsed {} items, result ID: {}",
            imageCount, token, parsedResult.getTotalItems(), result.getId());
      } catch (Exception e) {
        log.error("Error processing image(s) for token: {}", token, e);
        markTokenFailed(token, userMessage(e));
      }
    }, ocrTaskExecutor);
  }

  /** Only errors raised with their own status are worded for the shop; anything else is not. */
  static String userMessage(Exception e) {
    return e instanceof BaseException known && known.getErrorCode() != ErrorCode.INTERNAL_SERVER_ERROR
        ? known.getMessage()
        : READ_FAILED_MESSAGE;
  }

  private static String failureMessage(UploadToken uploadToken) {
    return uploadToken.getFailureMessage() != null
        ? uploadToken.getFailureMessage()
        : READ_FAILED_MESSAGE;
  }

  /**
   * Get upload status for a token.
   * 
   * @param token the token
   * @param userId the user ID for ownership validation
   * @return upload status response
   */
  @Transactional(readOnly = true)
  public UploadStatusResponse getUploadStatus(String token, String userId) {
    UploadToken uploadToken = getTokenStatus(token);
    uploadTokenValidator.validateTokenOwnership(uploadToken, userId);

    UploadStatusResponse response = uploadTokenMapper.toUploadStatusResponse(uploadToken);

    if (uploadToken.getStatus() == UploadToken.UploadStatus.FAILED) {
      response.setErrorMessage(failureMessage(uploadToken));
    }

    return response;
  }

  /**
   * Get parsed inventory items for a completed upload.
   * 
   * @param token the token
   * @param userId the user ID for ownership validation
   * @return parsed inventory list response
   */
  @Transactional
  public ParsedInventoryListResponse getParsedItems(String token, String userId) {
    UploadToken uploadToken = getTokenStatus(token);
    uploadTokenValidator.validateTokenOwnership(uploadToken, userId);
    uploadTokenValidator.validateTokenStatus(uploadToken, UploadToken.UploadStatus.COMPLETED);

    // Get parsed result
    ParsedInventoryResult result = parsedInventoryResultRepository.findByUploadTokenId(uploadToken.getId())
        .orElseThrow(() -> new ResourceNotFoundException("Parsed inventory result not found"));

    // Convert to response using mapper
    ParsedInventoryListResponse response = parsedInventoryMapper.toParsedInventoryListResponse(result);

    // Delete parsed result after retrieval since it's no longer needed
    parsedInventoryResultRepository.delete(result);
    log.info("Deleted parsed inventory result {} after successful retrieval for token: {}",
        result.getId(), token);

    return response;
  }

  // ========== Token Repository Operations ==========

  /**
   * Validate and get upload token.
   * 
   * @param token the token to validate
   * @return the upload token if valid
   * @throws ValidationException if token is invalid or expired
   */
  @Transactional(readOnly = true)
  public UploadToken validateAndGetToken(String token) {
    uploadTokenValidator.validateToken(token);

    UploadToken uploadToken = uploadTokenRepository.findByToken(token)
        .orElseThrow(() -> new ValidationException("Invalid upload token"));

    // Check if expired
    if (uploadTokenUtil.isExpired(uploadToken.getExpiresAt())) {
      uploadToken.setStatus(UploadToken.UploadStatus.EXPIRED);
      uploadTokenRepository.save(uploadToken);
      throw new ValidationException("Upload token has expired");
    }

    return uploadToken;
  }

  /**
   * Update token status.
   * 
   * @param token the token
   * @param status the new status
   */
  public void updateTokenStatus(String token, UploadToken.UploadStatus status) {
    UploadToken uploadToken = uploadTokenRepository.findByToken(token)
        .orElseThrow(() -> new ResourceNotFoundException("Upload token not found"));

    uploadToken.setStatus(status);
    uploadTokenRepository.save(uploadToken);
    log.info("Updated token {} status to {}", token, status);
  }

  /**
   * Mark token as completed with parsed inventory result.
   * 
   * @param token the token
   * @param parsedInventoryId the parsed inventory result ID
   */
  public void markTokenCompleted(String token, String parsedInventoryId) {
    UploadToken uploadToken = uploadTokenRepository.findByToken(token)
        .orElseThrow(() -> new ResourceNotFoundException("Upload token not found"));

    uploadToken.setStatus(UploadToken.UploadStatus.COMPLETED);
    uploadToken.setParsedInventoryId(parsedInventoryId);
    uploadTokenRepository.save(uploadToken);
    log.info("Marked token {} as completed with parsed inventory: {}", token, parsedInventoryId);
    metrics.record(
        ProductMetricsConstants.QR_TOKENS_TOTAL,
        1,
        "module",
        ProductMetricsConstants.MODULE,
        "operation",
        "consume");
  }

  /**
   * Mark token as failed.
   * 
   * @param token the token
   * @param errorMessage shown to the shop, so never a raw exception text
   */
  public void markTokenFailed(String token, String errorMessage) {
    UploadToken uploadToken = uploadTokenRepository.findByToken(token)
        .orElseThrow(() -> new ResourceNotFoundException("Upload token not found"));

    uploadToken.setStatus(UploadToken.UploadStatus.FAILED);
    uploadToken.setFailureMessage(errorMessage);
    uploadTokenRepository.save(uploadToken);
    log.warn("Marked token {} as failed: {}", token, errorMessage);
  }

  /**
   * Get upload status by token.
   * 
   * @param token the token
   * @return the upload token with current status
   */
  @Transactional(readOnly = true)
  public UploadToken getTokenStatus(String token) {
    return validateAndGetToken(token);
  }

  /**
   * Clean up expired tokens (runs every hour).
   */
  @Scheduled(fixedRate = 3600000) // 1 hour
  @Transactional
  public void cleanupExpiredTokens() {
    log.info("Cleaning up expired upload tokens");
    uploadTokenRepository.deleteByExpiresAtBefore(Instant.now());
  }
}
