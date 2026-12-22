package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import org.junit.jupiter.api.Test;

class QRUploadFailureMessageTest {

  @Test
  void anErrorWordedForTheShopIsShownAsIs() {
    assertThat(QRUploadService.userMessage(new BaseException(ErrorCode.SERVICE_BUSY, "Busy")))
        .isEqualTo("Busy");
    assertThat(QRUploadService.userMessage(new ValidationException("Retake the photo")))
        .isEqualTo("Retake the photo");
  }

  @Test
  void anInternalErrorNeverReachesTheShop() {
    assertThat(QRUploadService.userMessage(
        new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error parsing invoice: {503}")))
        .isEqualTo(QRUploadService.READ_FAILED_MESSAGE);
    assertThat(QRUploadService.userMessage(new IllegalStateException("boom")))
        .isEqualTo(QRUploadService.READ_FAILED_MESSAGE);
  }
}
