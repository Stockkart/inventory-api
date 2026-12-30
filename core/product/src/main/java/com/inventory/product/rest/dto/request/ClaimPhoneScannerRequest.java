package com.inventory.product.rest.dto.request;

/** Body of {@code POST /m/scan/claim}: the QR link's secret or the 6-digit code, one of the two. */
public record ClaimPhoneScannerRequest(String pairSecret, String pairCode) {}
