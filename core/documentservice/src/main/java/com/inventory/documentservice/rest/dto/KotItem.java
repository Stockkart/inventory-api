package com.inventory.documentservice.rest.dto;

import java.util.List;
import lombok.Data;

/** One line on a kitchen ticket. Deliberately carries no price, tax or total. */
@Data
public class KotItem {

  private String name;
  private Integer quantity;
  private String note;
  /** Names of the extras chosen, printed indented under the dish. Null or empty when none. */
  private List<String> extras;
}
