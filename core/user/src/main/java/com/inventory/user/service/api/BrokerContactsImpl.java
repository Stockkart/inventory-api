package com.inventory.user.service.api;

import com.inventory.user.api.BrokerContacts;
import com.inventory.user.domain.repository.BrokerUserRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BrokerContactsImpl implements BrokerContacts {

  @Autowired
  private BrokerUserRepository brokerUserRepository;

  @Override
  public List<BrokerContact> findByIds(Collection<String> brokerIds) {
    if (brokerIds == null || brokerIds.isEmpty()) {
      return List.of();
    }
    LinkedHashSet<String> ids = new LinkedHashSet<>();
    brokerIds.stream().filter(Objects::nonNull).forEach(ids::add);
    List<BrokerContact> out = new ArrayList<>();
    brokerUserRepository.findAllById(ids)
        .forEach(b -> out.add(new BrokerContact(b.getId(), b.getName(), b.getEmail(), b.getStatus())));
    return out;
  }
}
