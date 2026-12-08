package com.inventory.user.rest.dto.response;

import com.inventory.user.domain.model.BrokerStatus;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One broker in the tree. Deliberately no contact, KYC or bank fields: brokers read this too. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BrokerTreeNode {

  private String id;
  private String name;
  private BrokerStatus status;
  private String parentBrokerId;
  private int childCount;
  private int subtreeCount;
  private List<BrokerTreeNode> children;
}
