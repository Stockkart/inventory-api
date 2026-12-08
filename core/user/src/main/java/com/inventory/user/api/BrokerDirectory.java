package com.inventory.user.api;

import java.util.List;
import java.util.Optional;

/** Read-only broker lookup for other modules. Carries no contact or KYC data. */
public interface BrokerDirectory {

  Optional<BrokerInfo> find(String brokerId);

  /**
   * The broker and every ancestor, top-level broker first and the broker itself last, with the contact
   * details the self-sale check compares. Empty when the broker does not exist; an ancestor that no
   * longer exists is left out.
   */
  List<BrokerChainInfo> chainOf(String brokerId);

  /** {@code ancestorIds} runs from the top-level broker down to the direct parent; empty for a top-level broker. */
  record BrokerInfo(String id, BrokerStatus status, String name, String parentBrokerId, List<String> ancestorIds) {}

  record BrokerChainInfo(String brokerId, BrokerStatus status, String email, String phone) {}
}
