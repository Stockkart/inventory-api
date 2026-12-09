package com.inventory.user.service;

import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.rest.dto.response.BrokerTreeNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Builds the broker tree in memory from stored parent links. Nodes carry no contact or KYC data. */
@Service
public class BrokerTreeService {

  @Autowired
  private BrokerUserRepository brokerUserRepository;

  /** Every top-level broker with its whole subtree (admin). */
  public List<BrokerTreeNode> forest() {
    List<BrokerUser> all = brokerUserRepository.findAll();
    return build(all, null);
  }

  /** The broker's descendants only, as its direct children with nested children (one query). */
  public List<BrokerTreeNode> subtreeOf(String brokerId) {
    return build(brokerUserRepository.findByAncestorIdsContaining(brokerId), brokerId);
  }

  private static List<BrokerTreeNode> build(List<BrokerUser> brokers, String rootParentId) {
    Map<String, List<BrokerUser>> byParent = new HashMap<>();
    for (BrokerUser b : brokers) {
      byParent.computeIfAbsent(b.getParentBrokerId(), k -> new ArrayList<>()).add(b);
    }
    return nodes(byParent, rootParentId);
  }

  private static List<BrokerTreeNode> nodes(Map<String, List<BrokerUser>> byParent, String parentId) {
    List<BrokerTreeNode> result = new ArrayList<>();
    List<BrokerUser> kids = new ArrayList<>(byParent.getOrDefault(parentId, List.of()));
    kids.sort(Comparator.comparing(BrokerUser::getName, Comparator.nullsLast(Comparator.naturalOrder())));
    for (BrokerUser b : kids) {
      List<BrokerTreeNode> children = nodes(byParent, b.getId());
      int subtree = children.stream().mapToInt(c -> 1 + c.getSubtreeCount()).sum();
      result.add(new BrokerTreeNode(b.getId(), b.getName(), b.getStatus(), b.getParentBrokerId(),
          children.size(), subtree, children));
    }
    return result;
  }
}
