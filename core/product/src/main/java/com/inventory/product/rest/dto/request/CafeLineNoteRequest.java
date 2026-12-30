package com.inventory.product.rest.dto.request;

import lombok.Data;

/** The kitchen note of one bill line, named by its {@code lineRef} when it has one. */
@Data
public class CafeLineNoteRequest {
  private String lineRef;
  private String sellableRef;
  /** Blank takes the note off. */
  private String note;
}
