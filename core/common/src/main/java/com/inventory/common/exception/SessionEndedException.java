package com.inventory.common.exception;

import com.inventory.common.constants.ErrorCode;
import lombok.Getter;

/**
 * A 401 for a token that was valid until the server ended its session on purpose, with a reason
 * the client can act on. The error body carries {@code code} (the {@link ErrorCode} name) and
 * {@code details.reason}; any other {@link AuthenticationException} carries neither.
 */
@Getter
public class SessionEndedException extends AuthenticationException {

  /** Machine-readable reason, e.g. {@code SIGNED_IN_ELSEWHERE}. */
  private final String reason;

  public SessionEndedException(ErrorCode errorCode, String reason) {
    super(errorCode, errorCode.getMessage());
    this.reason = reason;
  }
}
