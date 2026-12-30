package com.inventory.product.rest.dto.request;

/** Body of {@code POST /m/scan/scans}. */
public record AddPhoneScanRequest(String barcode) {}
