package com.inventory.user.rest.dto.request;

import com.inventory.user.api.SellRight;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class BrokerSellRightsRequest {

  private List<SellRight> sellRights;
}
