package com.inventory.user.service.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.user.api.BrokerContacts.BrokerContact;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerContactsImplTest {

  @Mock private BrokerUserRepository brokerUserRepository;
  @InjectMocks private BrokerContactsImpl contacts;

  @Test
  void returnsNameEmailAndStatusOfTheBrokersThatExist() {
    when(brokerUserRepository.findAllById(new LinkedHashSet<>(List.of("b1", "gone"))))
        .thenReturn(List.of(BrokerUser.builder().id("b1").name("Asha").email("asha@example.com")
            .status(BrokerStatus.APPROVED).aadhaarLast4("1234").build()));

    assertThat(contacts.findByIds(Arrays.asList("b1", null, "gone", "b1")))
        .containsExactly(new BrokerContact("b1", "Asha", "asha@example.com", BrokerStatus.APPROVED));
  }

  @Test
  void noIdsMeansNoQuery() {
    assertThat(contacts.findByIds(List.of())).isEmpty();
    assertThat(contacts.findByIds(null)).isEmpty();
    verifyNoInteractions(brokerUserRepository);
  }
}
