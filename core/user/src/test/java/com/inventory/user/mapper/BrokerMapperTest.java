package com.inventory.user.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.user.domain.model.BrokerUser;
import java.util.List;
import org.junit.jupiter.api.Test;

class BrokerMapperTest {

  @Test
  void topLevelBrokerIsLevelZeroWhenAncestorsAreNullOrEmpty() {
    BrokerUser b = new BrokerUser();
    assertThat(BrokerMapper.toResponse(b).getLevel()).isZero();
    b.setAncestorIds(List.of());
    assertThat(BrokerMapper.toResponse(b).getLevel()).isZero();
  }

  @Test
  void levelIsTheNumberOfAncestors() {
    BrokerUser child = new BrokerUser();
    child.setAncestorIds(List.of("top"));
    BrokerUser grandChild = new BrokerUser();
    grandChild.setAncestorIds(List.of("top", "mid"));
    assertThat(BrokerMapper.toResponse(child).getLevel()).isEqualTo(1);
    assertThat(BrokerMapper.toResponse(grandChild).getLevel()).isEqualTo(2);
  }
}
