package com.inventory.plugins.hr;

import com.inventory.pluginengine.ConfiguredVerticalPlugin;
import com.inventory.pluginengine.InventoryVerticalValidator;
import com.inventory.pluginengine.capabilities.VerticalUiContributor;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** "HR only" shops: no inventory, so no validator, extension collection or SKU search. */
@Component
public class HrPlugin extends ConfiguredVerticalPlugin {

  private final HrUiContributor uiContributor;

  public HrPlugin(HrVerticalProperties properties, HrUiContributor uiContributor) {
    super(properties.getId(), properties.getVersion());
    this.uiContributor = uiContributor;
  }

  @Override
  public Optional<InventoryVerticalValidator> getInventoryValidator() {
    return Optional.empty();
  }

  @Override
  public Optional<VerticalUiContributor> getUiContributor() {
    return Optional.of(uiContributor);
  }
}
