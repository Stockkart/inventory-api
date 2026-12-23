package com.inventory.pluginengine.menu;

import java.util.List;
import lombok.Data;

/**
 * A set of choices defined once and attached to any number of dishes by id ("Choose your crust",
 * "Add toppings"). The guest or cashier picks between {@link #min} and {@link #max} options.
 */
@Data
public class ExtraGroup {

  /** Frozen slug derived from the name once; rides in the {@code sellableRef}. */
  private String id;

  private String name;

  /** A required group must be chosen from; {@code required} implies {@code min >= 1}. */
  private boolean required;

  private int min;
  private int max;
  private List<ExtraOption> options;
}
