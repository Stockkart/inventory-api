package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

import com.inventory.user.api.SellRight;
import com.inventory.user.domain.model.BrokerRules;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerRulesRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerRightsResolverTest {

  @Mock
  private BrokerRulesRepository rulesRepository;

  @InjectMocks
  private BrokerRightsResolver resolver;

  static SellRight right(String plan, String max) {
    return new SellRight(plan, new BigDecimal(max));
  }

  static BrokerRules rules(String brokerId, SellRight... rights) {
    return BrokerRules.builder().brokerId(brokerId).sellRights(List.of(rights)).build();
  }

  static BrokerUser broker(String id, String... ancestors) {
    return BrokerUser.builder().id(id).ancestorIds(List.of(ancestors)).build();
  }

  @Test
  void topLevelReturnsItsOwnRights() {
    when(rulesRepository.findByBrokerIdIn(anyCollection())).thenReturn(List.of(rules("t", right("STARTER", "30.00"))));
    assertThat(resolver.effective(broker("t"))).containsExactly(right("STARTER", "30.00"));
  }

  @Test
  void childWiderThanParentIsCutToTheParentsMax() {
    when(rulesRepository.findByBrokerIdIn(anyCollection())).thenReturn(List.of(
        rules("t", right("STARTER", "30.00")), rules("c", right("STARTER", "50.00"))));
    assertThat(resolver.effective(broker("c", "t"))).containsExactly(right("STARTER", "30.00"));
  }

  @Test
  void planMissingAtTheGrandparentIsDroppedEvenIfParentAndChildListIt() {
    when(rulesRepository.findByBrokerIdIn(anyCollection())).thenReturn(List.of(
        rules("t", right("STARTER", "30.00")),
        rules("p", right("STARTER", "40.00"), right("GROWTH", "20.00")),
        rules("c", right("STARTER", "35.00"), right("GROWTH", "10.00"))));
    assertThat(resolver.effective(broker("c", "t", "p"))).containsExactly(right("STARTER", "30.00"));
  }

  @Test
  void missingRulesDocumentMeansNoRights() {
    when(rulesRepository.findByBrokerIdIn(anyCollection())).thenReturn(List.of(rules("t", right("STARTER", "30.00"))));
    assertThat(resolver.effective(broker("c", "t"))).isEmpty();
  }

  @Test
  void missingAncestorDocumentMeansNoRights() {
    when(rulesRepository.findByBrokerIdIn(anyCollection())).thenReturn(List.of(
        rules("t", right("STARTER", "30.00")), rules("c", right("STARTER", "10.00"))));
    assertThat(resolver.effective(broker("c", "t", "p"))).isEmpty();
  }

  @Test
  void databaseOrderDoesNotMatter() {
    List<BrokerRules> docs = new ArrayList<>(List.of(
        rules("c", right("STARTER", "50.00")), rules("t", right("STARTER", "30.00")), rules("p", right("STARTER", "40.00"))));
    when(rulesRepository.findByBrokerIdIn(anyCollection())).thenReturn(docs);
    assertThat(resolver.effective(broker("c", "t", "p"))).containsExactly(right("STARTER", "30.00"));
  }
}
