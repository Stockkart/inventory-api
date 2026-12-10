package com.inventory.user.api;

import java.util.List;
import java.util.Optional;

/** A broker's rules, for other modules (vouchers, the sale ledger). */
public interface BrokerRulesApi {

  /** Own rights narrowed by every ancestor's; empty when any rules document on the way is missing. */
  List<SellRight> effectiveSellRights(String brokerId);

  Optional<PoolRule> poolRuleOf(String topBrokerId);

  Optional<CommissionRule> commissionRuleOf(String brokerId);

  /** The pool rule as the admin could save it (scale 2); throws ValidationException when it could not be saved. */
  PoolRule validatedPool(PoolRule rule);
}
