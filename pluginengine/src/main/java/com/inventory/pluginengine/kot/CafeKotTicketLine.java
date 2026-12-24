package com.inventory.pluginengine.kot;

import java.util.List;
import lombok.Builder;
import lombok.Data;

/** A line as the kitchen received it. Never carries price or tax. */
@Data
@Builder
public class CafeKotTicketLine {

  private String lineId;
  private String name;
  private Integer quantity;
  private String note;
  /** Names of the extras chosen, shown under the dish. Null or empty when none. */
  private List<String> extras;
}
