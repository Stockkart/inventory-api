package com.inventory.product.rest.dto.response;

import java.time.Instant;
import java.util.List;

/** The computer's view of its session, with the scans after the number it asked for. */
public record PhoneScannerScansResponse(
    String sessionId,
    /** False once disconnected, replaced or past {@code expiresAt}. */
    boolean active,
    boolean phoneConnected,
    Instant phoneConnectedAt,
    Instant expiresAt,
    /** When the open QR / code stops working; null when none is open. */
    Instant pairExpiresAt,
    /** Number of the newest scan (0 = none yet). */
    long lastSeq,
    List<PhoneScanDto> scans) {

  public record PhoneScanDto(long seq, String barcode, String productName, Instant at) {}
}
