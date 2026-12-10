package com.inventory.user.service.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import com.inventory.notifications.api.EmailSender;

import com.inventory.user.api.BrokerDirectory.BrokerChainInfo;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.model.BrokerNotice;
import com.inventory.user.domain.repository.BrokerBankChangeRepository;
import com.inventory.user.domain.repository.BrokerNoticeRepository;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.api.BrokerDirectory.BrokerInfo;
import com.inventory.user.domain.model.BrokerBankChange;
import static org.mockito.Mockito.verify;
import org.mockito.ArgumentCaptor;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class BrokerDirectoryImplTest {

  @Mock private BrokerUserRepository repository;
  @Mock private BrokerBankChangeRepository bankChanges;
  @Mock private BrokerNoticeRepository notices;
  @Mock private com.inventory.notifications.api.Messaging messaging;
  @InjectMocks private BrokerDirectoryImpl directory;

  @Test
  void infoCarriesTheMaskedBankSnapshotAndTheWithdrawalFlags() {
    BrokerUser b = broker("g", List.of());
    b.setBankHolderName("Asha");
    b.setBankName("HDFC");
    b.setBankAccountCipher("cipher");
    b.setBankAccountLast4("1234");
    b.setIfsc("HDFC0001234");
    b.setWithdrawalsBlocked(true);
    when(repository.findById("g")).thenReturn(Optional.of(b));
    when(bankChanges.findByBrokerIdAndStatus("g", BrokerBankChange.PENDING)).thenReturn(Optional.of(
        BrokerBankChange.builder().accountCipher("newCipher").build()));

    BrokerInfo info = directory.find("g").orElseThrow();

    assertThat(info.withdrawalsBlocked()).isTrue();
    assertThat(info.bankComplete()).isTrue();
    assertThat(info.bankChangePending()).isTrue();
    assertThat(info.bank().holderName()).isEqualTo("Asha");
    assertThat(info.bank().accountMasked()).isEqualTo("••••1234");
    assertThat(info.bank().ifsc()).isEqualTo("HDFC0001234");
  }

  @Test
  void aPendingNonBankChangeDoesNotBlockWithdrawals() {
    when(repository.findById("g")).thenReturn(Optional.of(broker("g", List.of())));
    when(bankChanges.findByBrokerIdAndStatus("g", BrokerBankChange.PENDING)).thenReturn(Optional.of(
        BrokerBankChange.builder().address("New Addr").build()));

    assertThat(directory.find("g").orElseThrow().bankChangePending()).isFalse();
  }

  @Test
  void aBrokerWithoutBankDetailsIsNotBankComplete() {
    when(repository.findById("g")).thenReturn(Optional.of(broker("g", List.of())));

    assertThat(directory.find("g").orElseThrow().bankComplete()).isFalse();
    assertThat(directory.find("g").orElseThrow().bankChangePending()).isFalse();
  }

  @Test
  void notifySavesANoticeForTheBroker() {
    when(repository.findById("g")).thenReturn(Optional.of(broker("g", List.of())));

    directory.notify("g", "Paid", "Your withdrawal was paid.");

    ArgumentCaptor<BrokerNotice> n = ArgumentCaptor.forClass(BrokerNotice.class);
    verify(notices).save(n.capture());
    assertThat(n.getValue().getBrokerId()).isEqualTo("g");
    assertThat(n.getValue().getText()).isEqualTo("Your withdrawal was paid.");
  }

  @Test
  void directoryEmailGoesOutOnBrokerSender() {
    when(repository.findById("g")).thenReturn(Optional.of(broker("g", List.of())));
    when(messaging.canSend(EmailSender.BROKER)).thenReturn(true);

    directory.notify("g", "Paid", "Your withdrawal was paid.");

    verify(messaging).sendEmail(eq(EmailSender.BROKER), eq("g@x.in"),
        anyString(), anyString(), anyMap());
  }

  @Test
  void directoryEmailSkippedWhenOff() {
    when(repository.findById("g")).thenReturn(Optional.of(broker("g", List.of())));
    ReflectionTestUtils.setField(directory, "emailBrokerEnabled", false);

    directory.notify("g", "Paid", "Your withdrawal was paid.");

    verify(notices).save(any(BrokerNotice.class));
    verify(messaging, never()).sendEmail(any(EmailSender.class), anyString(), anyString(), anyString(), anyMap());
  }

  @Test
  void directoryEmailSkippedWhenNoBrokerKey() {
    when(repository.findById("g")).thenReturn(Optional.of(broker("g", List.of())));
    when(messaging.canSend(EmailSender.BROKER)).thenReturn(false);

    directory.notify("g", "Paid", "Your withdrawal was paid.");

    verify(notices).save(any(BrokerNotice.class));
    verify(messaging, never()).sendEmail(any(EmailSender.class), anyString(), anyString(), anyString(), anyMap());
  }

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
