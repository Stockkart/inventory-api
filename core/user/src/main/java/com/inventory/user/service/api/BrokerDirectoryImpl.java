package com.inventory.user.service.api;

import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.domain.repository.BrokerUserRepository;
import java.util.List;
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
}
