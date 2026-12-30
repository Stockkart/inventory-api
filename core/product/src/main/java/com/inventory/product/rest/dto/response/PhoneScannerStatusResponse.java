package com.inventory.product.rest.dto.response;

import java.time.Instant;

/** The phone's view of its session. */
public record PhoneScannerStatusResponse(String shopName, Instant expiresAt, boolean computerOnline) {}
