package com.inventory.plan.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.rest.dto.response.ShopAddOnResponse;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

class AddOnMapperTest {

  @Test
  void aShopAddOnNotStartedYetSaysWhenItStarts() {
    Instant now = Instant.parse("2026-12-31T00:00:00Z");
    Instant start = now.plusSeconds(60);

    ShopAddOnResponse response = Mappers.getMapper(AddOnMapper.class)
        .toShopAddOnResponse(ShopAddOn.builder().startsAt(start).expiresAt(start.plusSeconds(60)).build(), now);

    assertThat(response.isLive()).isFalse();
    assertThat(response.getStartsAt()).isEqualTo(start);
  }
}
