package com.inventory.common.util;

import jakarta.servlet.http.HttpServletRequest;

/** The address of the caller behind the hosting proxy. */
public final class ClientIps {

  private ClientIps() {}

  /**
   * The last {@code X-Forwarded-For} entry (the one the hosting proxy appends, which the client
   * cannot choose), else the socket address.
   */
  public static String of(HttpServletRequest request) {
    String forwarded = request.getHeader("X-Forwarded-For");
    if (forwarded != null && !forwarded.isBlank()) {
      String[] hops = forwarded.split(",");
      String last = hops[hops.length - 1].trim();
      if (!last.isEmpty()) {
        return last;
      }
    }
    return request.getRemoteAddr();
  }
}
