package com.inventory.product.branding;

/** The box a stored image is shrunk to fit and its largest size, as {@link BrandingKind} holds for bills. */
public record ImageBox(int maxWidth, int maxHeight, int maxBytes) {}
