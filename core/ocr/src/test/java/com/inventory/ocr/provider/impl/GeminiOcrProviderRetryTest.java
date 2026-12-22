package com.inventory.ocr.provider.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;

class GeminiOcrProviderRetryTest {

  private final AtomicInteger calls = new AtomicInteger();

  private static HttpServerErrorException overloaded() {
    return new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE);
  }

  @Test
  void anOverloadedAnswerIsTriedAgain() {
    String body = GeminiOcrProvider.withRetry(() -> {
      if (calls.incrementAndGet() < 3) {
        throw overloaded();
      }
      return "read";
    }, 0, 0);

    assertThat(body).isEqualTo("read");
    assertThat(calls).hasValue(3);
  }

  @Test
  void stillOverloadedEndsWithAMessageForTheShop() {
    assertThatThrownBy(() -> GeminiOcrProvider.withRetry(() -> {
      calls.incrementAndGet();
      throw overloaded();
    }, 0, 0))
        .isInstanceOfSatisfying(BaseException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_BUSY))
        .hasMessage(GeminiOcrProvider.BUSY_MESSAGE);
    assertThat(calls).hasValue(3);
  }

  @Test
  void aBadRequestIsNotTriedAgain() {
    assertThatThrownBy(() -> GeminiOcrProvider.withRetry(() -> {
      calls.incrementAndGet();
      throw new HttpClientErrorException(HttpStatus.BAD_REQUEST);
    }, 0, 0)).isInstanceOf(HttpClientErrorException.class);
    assertThat(calls).hasValue(1);
  }
}
