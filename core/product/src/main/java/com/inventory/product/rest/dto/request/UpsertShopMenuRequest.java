package com.inventory.product.rest.dto.request;

import com.inventory.pluginengine.menu.ExtraGroup;
import com.inventory.pluginengine.menu.MenuSection;
import java.util.List;
import lombok.Data;

@Data
public class UpsertShopMenuRequest {

  private Integer revision;
  private List<MenuSection> sections;
  /** Null keeps the stored groups; an empty list clears them. */
  private List<ExtraGroup> extraGroups;
  /** Null leaves the stored choice as it is. */
  private Boolean menuPricesIncludeGst;
}
