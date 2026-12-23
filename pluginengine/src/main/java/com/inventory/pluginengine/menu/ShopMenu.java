package com.inventory.pluginengine.menu;

import java.time.Instant;
import java.util.List;
import lombok.Data;

@Data
public class ShopMenu {

  private String id;
  private String shopId;
  private String verticalId;
  private String pluginVersion;
  private Integer revision;
  private List<MenuSection> sections;
  /** Groups dishes point at by id; see {@link MenuItem#getExtraGroupIds()}. */
  private List<ExtraGroup> extraGroups;
  private Instant updatedAt;
  private String updatedBy;
}
