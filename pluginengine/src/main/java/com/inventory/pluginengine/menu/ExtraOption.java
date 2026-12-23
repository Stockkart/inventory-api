package com.inventory.pluginengine.menu;

import java.math.BigDecimal;
import lombok.Data;

/**
 * One choice inside an {@link ExtraGroup}: Thin crust, Extra cheese. Like a {@link MenuRate}, the
 * {@link #id} is the identity (it rides in the {@code sellableRef}) and is frozen once derived;
 * {@link #name} is display text only.
 */
@Data
public class ExtraOption {

  private String id;
  private String name;

  /** Added to the dish's unit price. Zero or more; null reads as zero. */
  private BigDecimal price;

  /** Veg / egg / non-veg mark, same meaning as on a dish. */
  private FoodType foodType;

  /** Null reads as available. */
  private Boolean available;
}
