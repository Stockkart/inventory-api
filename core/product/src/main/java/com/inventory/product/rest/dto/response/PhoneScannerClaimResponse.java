package com.inventory.product.rest.dto.response;

import java.time.Instant;

/** The phone's token for this session, returned once; the server keeps only its hash. */
public record PhoneScannerClaimResponse(String deviceToken, String shopName, Instant expiresAt) {}
