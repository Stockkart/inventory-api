package com.inventory.user.service.api;

import com.inventory.common.tx.MongoTx;
import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.domain.model.BrokerBankChange;
import com.inventory.user.domain.model.BrokerNotice;
import com.inventory.user.domain.repository.BrokerBankChangeRepository;
import com.inventory.user.domain.repository.BrokerNoticeRepository;
import com.inventory.user.service.FieldCipher;
import java.time.Instant;
import org.springframework.web.util.HtmlUtils;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class BrokerDirectoryImpl implements BrokerDirectory {

  @Autowired
  private BrokerUserRepository brokerUserRepository;
  @Autowired
  private BrokerBankChangeRepository bankChangeRepository;
  @Autowired
  private BrokerNoticeRepository noticeRepository;
  @Autowired
  private Messaging messaging;
  @Autowired
  private FieldCipher fieldCipher;

  @Value("${email.broker.enabled:true}")
  boolean emailBrokerEnabled = true;

  @Override
  public Optional<BrokerInfo> find(String brokerId) {
    return brokerUserRepository.findById(brokerId).map(b -> {
      boolean bankComplete = hasText(b.getBankHolderName()) && hasText(b.getBankName())
          && hasText(b.getBankAccountCipher()) && hasText(b.getBankAccountLast4()) && hasText(b.getIfsc());
      BankSnapshot bank = bankComplete ? new BankSnapshot(b.getBankHolderName(), b.getBankName(),
          "••••" + b.getBankAccountLast4(), b.getIfsc()) : null;
      return new BrokerInfo(b.getId(), b.getStatus(), b.getName(), b.getParentBrokerId(),
          b.getAncestorIds() == null ? List.of() : b.getAncestorIds(), b.isWithdrawalsBlocked(), bankComplete,
          bankChangeRepository.findByBrokerIdAndStatus(b.getId(), BrokerBankChange.PENDING)
              .map(BrokerBankChange::touchesBank).orElse(false), bank,
          bankComplete ? b.getBankAccountCipher() : null);
    });
  }

  @Override
  public Map<String, String> namesOf(Collection<String> brokerIds) {
    Map<String, String> names = new HashMap<>();
    brokerUserRepository.findAllById(brokerIds).forEach(b -> names.put(b.getId(), b.getName()));
    return names;
  }

  @Override
  public String decryptBankAccount(String cipher) {
    return fieldCipher.decrypt(cipher);
  }

  @Override
  public void notify(String brokerId, String subject, String text) {
    brokerUserRepository.findById(brokerId).ifPresent(b -> {
      noticeRepository.save(BrokerNotice.builder().brokerId(b.getId()).text(text).createdAt(Instant.now()).build());
      if (!emailBrokerEnabled || !messaging.canSend(EmailSender.BROKER)) {
        return;
      }
      MongoTx.afterCommit(() -> messaging.sendEmail(EmailSender.BROKER, b.getEmail(), subject,
          "<p>Hello " + HtmlUtils.htmlEscape(String.valueOf(b.getName())) + ",</p><p>" + HtmlUtils.htmlEscape(text) + "</p>",
          Map.of("kind", "BROKER_NOTICE", "brokerId", b.getId())));
    });
  }

  private static boolean hasText(String s) {
    return s != null && !s.isBlank();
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
