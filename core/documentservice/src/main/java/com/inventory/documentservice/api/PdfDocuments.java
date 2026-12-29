package com.inventory.documentservice.api;

import java.util.List;

/** Puts finished PDFs together. */
public interface PdfDocuments {

  /** @return one PDF with every page of each part, in order; each page keeps its own size */
  byte[] join(List<byte[]> parts);
}
