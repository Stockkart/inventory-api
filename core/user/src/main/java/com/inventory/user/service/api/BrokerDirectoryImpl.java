package com.inventory.user.service.api;

import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BrokerDirectoryImpl implements BrokerDirectory {

  @Autowired
  private BrokerUserRepository brokerUserRepository;

  @Override
  public Optional<BrokerInfo> find(String brokerId) {
    return brokerUserRepository.findById(brokerId).map(b -> new BrokerInfo(b.getId(), b.getStatus(), b.getName(),
        b.getParentBrokerId(), b.getAncestorIds() == null ? List.of() : b.getAncestorIds()));
  }

  @Override
  public List<BrokerChainInfo> chainOf(String brokerId) {
    Optional<BrokerUser> broker = brokerUserRepository.findById(brokerId);
    if (broker.isEmpty()) {
      return List.of();
    }
    List<String> ids = new ArrayList<>(broker.get().getAncestorIds() == null ? List.of() : broker.get().getAncestorIds());
    ids.add(brokerId);
    Map<String, BrokerUser> byId = new HashMap<>();
    brokerUserRepository.findAllById(ids).forEach(b -> byId.put(b.getId(), b));
    return ids.stream().map(byId::get).filter(Objects::nonNull)
        .map(b -> new BrokerChainInfo(b.getId(), b.getStatus(), b.getEmail(), b.getPhone())).toList();
  }
}
