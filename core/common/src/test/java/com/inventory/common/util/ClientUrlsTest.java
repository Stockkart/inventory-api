package com.inventory.common.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ClientUrlsTest {

  @Test
  void firstOriginOfTheListIsTheWebsite() {
    assertEquals("https://stockkart.co.in",
        ClientUrls.primary("https://stockkart.co.in,app://stockkart"));
    assertEquals("https://stockkart.co.in",
        ClientUrls.primary(" https://stockkart.co.in/ , app://stockkart "));
  }

  @Test
  void singleValueAndEdgeCasesKeepWorking() {
    assertEquals("http://localhost:3000", ClientUrls.primary("http://localhost:3000"));
    assertEquals("http://localhost:3000", ClientUrls.primary("http://localhost:3000/"));
    assertEquals("", ClientUrls.primary(""));
    assertEquals("", ClientUrls.primary(null));
    assertEquals("app://stockkart", ClientUrls.primary(",app://stockkart"));
  }
}
