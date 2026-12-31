package com.inventory.user.api;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Read-only broker lookup for other modules. Carries no contact or KYC data. */
public interface BrokerDirectory {

  Optional<BrokerInfo> find(String brokerId);

  /** Names by broker id, in one read; unknown ids are left out. */
  Map<String, String> namesOf(Collection<String> brokerIds);

  /**
   * The broker and every ancestor, top-level broker first and the broker itself last, with the contact
   * details the self-sale check compares. Empty when the broker does not exist; an ancestor that no
   * longer exists is left out.
   */
  List<BrokerChainInfo> chainOf(String brokerId);

  /** {@code ancestorIds} runs from the top-level broker down to the direct parent; empty for a top-level broker. */
  record BrokerInfo(String id, BrokerStatus status, String name, String parentBrokerId, List<String> ancestorIds,
      boolean withdrawalsBlocked, boolean bankComplete, boolean bankChangePending, BankSnapshot bank,
      String bankAccountCipher) {

    public BrokerInfo(String id, BrokerStatus status, String name, String parentBrokerId, List<String> ancestorIds) {
      this(id, status, name, parentBrokerId, ancestorIds, false, false, false, null, null);
    }
  }

  /** Where a withdrawal is paid; the account number is masked, never full. Null when no bank details are held. */
  record BankSnapshot(String holderName, String bankName, String accountMasked, String ifsc) {}

  /** The plain account number behind a stored cipher ({@link BrokerInfo#bankAccountCipher()}); for an audited admin reveal only. */
  String decryptBankAccount(String cipher);

  /** Puts a notice on the broker's pages and emails it. Nothing happens for an unknown broker. */
  void notify(String brokerId, String subject, String text);

  record BrokerChainInfo(String brokerId, BrokerStatus status, String email, String phone) {}
}
