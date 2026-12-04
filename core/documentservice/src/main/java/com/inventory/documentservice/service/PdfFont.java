package com.inventory.documentservice.service;

import java.io.InputStream;
import java.util.function.Supplier;

/**
 * A TrueType font to embed in a PDF. {@code source} is asked for a fresh stream each time the
 * renderer needs the font bytes, so the caller owns no open stream between conversions.
 */
public record PdfFont(String family, int weight, Supplier<InputStream> source) {}
