package com.inventory.documentservice.api;

/** Renders kitchen order tickets. */
public interface KotDocuments {

  /** @return the ticket as a thermal PDF, as wide as its roll prints */
  byte[] pdf(KotDocument document);
}
