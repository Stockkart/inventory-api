package com.inventory.user.service;

import com.inventory.user.api.SellRight;
import com.inventory.user.domain.model.BrokerRules;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerRulesRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** A broker's effective selling rights: its own, narrowed by every ancestor's (one query). */
@Service
public class BrokerRightsResolver {

  @Autowired
  private BrokerRulesRepository rulesRepository;

  /** Walks top-level broker to {@code broker}, keeping only plans every step lists, at the lowest max. */
  public List<SellRight> effective(BrokerUser broker) {
    List<String> chain = new ArrayList<>(broker.getAncestorIds() == null ? List.of() : broker.getAncestorIds());
    chain.add(broker.getId());
    Map<String, BrokerRules> byBroker = rulesRepository.findByBrokerIdIn(chain).stream()
        .collect(Collectors.toMap(BrokerRules::getBrokerId, Function.identity(), (a, b) -> a));
    List<SellRight> allowed = null;
    for (String id : chain) {
      BrokerRules rules = byBroker.get(id);
      if (rules == null || rules.getSellRights() == null) {
        return List.of();
      }
      allowed = allowed == null ? narrow(rules.getSellRights(), rules.getSellRights()) : narrow(rules.getSellRights(), allowed);
    }
    return allowed;
  }

  /** {@code own} cut down to the plans {@code limit} lists, each at the lower of the two maxima. */
  public static List<SellRight> narrow(List<SellRight> own, List<SellRight> limit) {
    Map<String, BigDecimal> cap = new LinkedHashMap<>();
    limit.forEach(r -> cap.merge(r.planCode(), r.maxDiscountPercent(), BigDecimal::min));
    Map<String, BigDecimal> kept = new LinkedHashMap<>();
    own.forEach(r -> {
      if (cap.containsKey(r.planCode())) {
        kept.merge(r.planCode(), r.maxDiscountPercent().min(cap.get(r.planCode())), BigDecimal::min);
      }
    });
    List<SellRight> result = new ArrayList<>();
    kept.forEach((plan, max) -> result.add(new SellRight(plan, max)));
    return result;
  }
}
