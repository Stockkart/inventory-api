package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.user.domain.model.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.rest.dto.response.BrokerTreeNode;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerTreeServiceTest {

  @Mock
  private BrokerUserRepository brokerUserRepository;

  @InjectMocks
  private BrokerTreeService service;

  // top -> mid -> low -> leaf ; top -> sibling ; other (separate root)
  private static final BrokerUser TOP = b("top", null, List.of());
  private static final BrokerUser MID = b("mid", "top", List.of("top"));
  private static final BrokerUser LOW = b("low", "mid", List.of("top", "mid"));
  private static final BrokerUser LEAF = b("leaf", "low", List.of("top", "mid", "low"));
  private static final BrokerUser SIBLING = b("sibling", "top", List.of("top"));
  private static final BrokerUser OTHER = b("other", null, List.of());

  @Test
  void wholeForestHasRootsWithCorrectCounts() {
    when(brokerUserRepository.findAll()).thenReturn(List.of(LEAF, TOP, OTHER, SIBLING, MID, LOW));

    List<BrokerTreeNode> roots = service.forest();

    assertThat(roots).extracting(BrokerTreeNode::getId).containsExactlyInAnyOrder("top", "other");
    BrokerTreeNode top = roots.stream().filter(n -> n.getId().equals("top")).findFirst().orElseThrow();
    assertThat(top.getChildCount()).isEqualTo(2);
    assertThat(top.getSubtreeCount()).isEqualTo(4);
    BrokerTreeNode mid = top.getChildren().stream().filter(n -> n.getId().equals("mid")).findFirst().orElseThrow();
    assertThat(mid.getChildCount()).isEqualTo(1);
    assertThat(mid.getSubtreeCount()).isEqualTo(2);
    assertThat(mid.getChildren().get(0).getChildren().get(0).getId()).isEqualTo("leaf");
  }

  @Test
  void subtreeOfMidHasOnlyMidsDescendants() {
    when(brokerUserRepository.findByAncestorIdsContaining("mid")).thenReturn(List.of(LOW, LEAF));

    List<BrokerTreeNode> nodes = service.subtreeOf("mid");

    assertThat(nodes).extracting(BrokerTreeNode::getId).containsExactly("low");
    assertThat(nodes.get(0).getSubtreeCount()).isEqualTo(1);
    assertThat(nodes.get(0).getChildren()).extracting(BrokerTreeNode::getId).containsExactly("leaf");
  }

  @Test
  void treeNodesCarryNoContactOrKycFields() {
    List<String> names = Arrays.stream(BrokerTreeNode.class.getDeclaredFields()).map(Field::getName).toList();
    assertThat(names).containsExactlyInAnyOrder(
        "id", "name", "status", "parentBrokerId", "childCount", "subtreeCount", "children");
  }

  private static BrokerUser b(String id, String parent, List<String> ancestors) {
    return BrokerUser.builder().id(id).name(id).email(id + "@x.io").phone("1").status(BrokerStatus.APPROVED)
        .parentBrokerId(parent).ancestorIds(ancestors).build();
  }
}
