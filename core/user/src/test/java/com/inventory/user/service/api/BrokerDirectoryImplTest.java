package com.inventory.user.service.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.user.api.BrokerDirectory.BrokerChainInfo;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerDirectoryImplTest {

  @Mock private BrokerUserRepository repository;
  @InjectMocks private BrokerDirectoryImpl directory;

  private static BrokerUser broker(String id, List<String> ancestors) {
    BrokerUser b = new BrokerUser();
    b.setId(id);
    b.setStatus(BrokerStatus.APPROVED);
    b.setEmail(id + "@x.in");
    b.setPhone("9" + id);
    b.setAncestorIds(ancestors);
    return b;
  }

  @Test
  void chainRunsFromTheTopBrokerDownToTheSellerWithContacts() {
    when(repository.findById("g")).thenReturn(Optional.of(broker("g", List.of("p", "c"))));
    when(repository.findAllById(List.of("p", "c", "g")))
        .thenReturn(List.of(broker("g", List.of()), broker("p", List.of()), broker("c", List.of())));

    assertThat(directory.chainOf("g")).extracting(BrokerChainInfo::brokerId).containsExactly("p", "c", "g");
    assertThat(directory.chainOf("g").get(0).email()).isEqualTo("p@x.in");
    assertThat(directory.chainOf("g").get(2).phone()).isEqualTo("9g");
  }

  @Test
  void aTopLevelBrokerIsItsOwnChainAndAnUnknownBrokerHasNone() {
    when(repository.findById("p")).thenReturn(Optional.of(broker("p", null)));
    when(repository.findAllById(List.of("p"))).thenReturn(List.of(broker("p", null)));
    when(repository.findById("zz")).thenReturn(Optional.empty());

    assertThat(directory.chainOf("p")).extracting(BrokerChainInfo::brokerId).containsExactly("p");
    assertThat(directory.chainOf("zz")).isEmpty();
  }
}
