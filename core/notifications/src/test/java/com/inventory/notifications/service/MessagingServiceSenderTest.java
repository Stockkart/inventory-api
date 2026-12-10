package com.inventory.notifications.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.metrics.MetricsWrapper;
import com.inventory.notifications.adapter.ResendEmailAdapter;
import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.api.EmailTemplate;
import com.inventory.notifications.domain.model.OutboundMessage;
import com.inventory.notifications.domain.repository.OutboundMessageRepository;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** Sender overloads: skipped at queue time when the sender cannot send, sender stored on the row. */
class MessagingServiceSenderTest {

  private final OutboundMessageRepository repository = mock(OutboundMessageRepository.class);
  private final ResendEmailAdapter adapter = mock(ResendEmailAdapter.class);
  private MessagingService service;

  @BeforeEach
  void setUp() {
    service = new MessagingService();
    ReflectionTestUtils.setField(service, "outboundMessageRepository", repository);
    ReflectionTestUtils.setField(service, "metrics", mock(MetricsWrapper.class));
    ReflectionTestUtils.setField(service, "emailAdapter", adapter);
    when(repository.save(any(OutboundMessage.class))).thenAnswer(i -> i.getArgument(0));
  }

  @Test
  void canSendFalseWhenNoAdapterBean() {
    ReflectionTestUtils.setField(service, "emailAdapter", null);
    assertFalse(service.canSend(EmailSender.DEFAULT));
  }

  @Test
  void canSendFollowsAdapter() {
    when(adapter.has(EmailSender.LOGIN_ALERT)).thenReturn(false);
    assertFalse(service.canSend(EmailSender.LOGIN_ALERT));
  }

  @Test
  void skipsSenderThatCannotSend() {
    when(adapter.has(EmailSender.LOGIN_ALERT)).thenReturn(false);
    service.sendEmail(EmailSender.LOGIN_ALERT, "a@b.c", "s", "<p>b</p>", Map.of());
    verify(repository, never()).save(any());
  }

  @Test
  void storesSenderOnMessage() {
    when(adapter.has(EmailSender.BROKER)).thenReturn(true);
    service.sendEmail(EmailSender.BROKER, "a@b.c", "s", "<p>b</p>", Map.of());
    ArgumentCaptor<OutboundMessage> captor = ArgumentCaptor.forClass(OutboundMessage.class);
    verify(repository).save(captor.capture());
    assertEquals(EmailSender.BROKER, captor.getValue().getSender());
  }

  @Test
  void oldMethodsSkipWhenMainKeyMissing() {
    when(adapter.has(EmailSender.DEFAULT)).thenReturn(false);
    service.sendEmail("a@b.c", "s", "<p>b</p>", Map.of());
    service.sendEmailWithTemplate("a@b.c", EmailTemplate.values()[0], Map.of());
    verify(repository, never()).save(any());
  }
}
