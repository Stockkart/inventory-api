package com.inventory.product.rest.dto.request;

/** Body of {@code POST /api/v1/phone-scanner/sessions}; the whole body may be left out. */
public record CreatePhoneScannerSessionRequest(
    /** The computer's previous session, ended when the new one starts. Optional. */
    String replacesSessionId) {}
