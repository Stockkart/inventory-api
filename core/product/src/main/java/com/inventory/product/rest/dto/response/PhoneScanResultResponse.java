package com.inventory.product.rest.dto.response;

/** What the phone shows after a scan. */
public record PhoneScanResultResponse(
    long seq,
    String barcode,
    /** The shop's product with this barcode; null = not found in this shop. */
    String productName,
    /** False when the computer has not read its scans for a while (Scan & Sell not open). */
    boolean computerOnline) {}
