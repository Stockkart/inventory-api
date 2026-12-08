package com.inventory.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientIpsTest {

  @Test
  void takesTheLastForwardedEntryBecauseTheHostingProxyAppendsIt() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("X-Forwarded-For", "6.6.6.6, 203.0.113.7");
    request.setRemoteAddr("10.0.0.9");

    assertThat(ClientIps.of(request)).isEqualTo("203.0.113.7");
  }

  @Test
  void usesTheSocketAddressWhenThereIsNoForwardedHeader() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRemoteAddr("10.0.0.9");

    assertThat(ClientIps.of(request)).isEqualTo("10.0.0.9");
  }

  @Test
  void usesTheSocketAddressWhenTheForwardedHeaderIsBlank() {
    MockHttpServletRequest blank = new MockHttpServletRequest();
    blank.addHeader("X-Forwarded-For", "  ");
    blank.setRemoteAddr("10.0.0.9");
    assertThat(ClientIps.of(blank)).isEqualTo("10.0.0.9");
  }
}
