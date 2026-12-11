package com.inventory.documentservice.api;

/**
 * A shop's logo, signature and watermark as a bill is to print them. Built by the server for one
 * print, from images it has re-encoded itself; a part is {@code null} when it is not printed.
 *
 * @param logo the logo, or {@code null}
 * @param logoPosition {@code LEFT}, {@code CENTER} or {@code RIGHT}
 * @param logoSize {@code SMALL}, {@code MEDIUM} or {@code LARGE}
 * @param signature the signature shown above "Authorised Signatory", or {@code null}
 * @param signatureSize {@code SMALL}, {@code MEDIUM} or {@code LARGE}
 * @param watermark the watermark, already faded and turned, or {@code null}
 */
public record InvoiceBrandingView(
    Image logo,
    String logoPosition,
    String logoSize,
    Image signature,
    String signatureSize,
    Image watermark) {

  /**
   * One image.
   *
   * @param dataUri {@code data:image/png;base64,...} or {@code data:image/jpeg;base64,...}
   * @param widthPx pixels
   * @param heightPx pixels
   */
  public record Image(String dataUri, int widthPx, int heightPx) {}

  /** True when there is nothing to print. */
  public boolean isEmpty() {
    return logo == null && signature == null && watermark == null;
  }
}
