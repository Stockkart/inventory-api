package com.inventory.product.rest.dto.response;

import java.time.Instant;

/** What the computer shows to pair a phone: the QR link and the 6-digit code. */
public record PhoneScannerPairingResponse(
    String sessionId, String pairUrl, String pairCode, Instant pairExpiresAt, Instant expiresAt) {}
