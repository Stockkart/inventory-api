package com.inventory.plugins.hr;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "vertical.plugins.hr")
public class HrVerticalProperties {

  private String id;
  private String version;
}
