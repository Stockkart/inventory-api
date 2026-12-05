package com.inventory.common.util;

/**
 * {@code CLIENT_URL} lists every origin the shop app may call the API from, comma-separated: the
 * website first, then the desktop app ({@code https://stockkart.co.in,app://stockkart}). CORS
 * wants the whole list; a link put in a QR code, an e-mail or a message wants one address a
 * browser can open, which is the first entry. Building a link from the raw value produced
 * {@code https://stockkart.co.in,app://stockkart/m/upload?...}.
 */
public final class ClientUrls {

  private ClientUrls() {}

  /** The first origin of the list, without a trailing slash; blank entries are skipped. */
  public static String primary(String clientUrl) {
    if (clientUrl == null) {
      return "";
    }
    for (String part : clientUrl.split(",")) {
      String origin = part.trim();
      if (!origin.isEmpty()) {
        return origin.replaceAll("/+$", "");
      }
    }
    return "";
  }
}
