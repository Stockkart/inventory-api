package com.inventory.notifications.adapter;

import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.domain.model.OutboundMessage;
import com.inventory.notifications.utils.MessagingUtils;
import com.resend.Resend;
import com.resend.core.exception.ResendException;
import com.resend.services.emails.model.Attachment;
import com.resend.services.emails.model.CreateEmailOptions;
import com.resend.services.emails.model.CreateEmailResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Component
@ConditionalOnProperty(name = "messaging.email.enabled", havingValue = "true")
public class ResendEmailAdapter implements ChannelAdapter {

  @Value("${messaging.email.api-key:}")
  private String apiKey;

  @Value("${messaging.email.from-email:notifications@example.com}")
  private String fromEmail;

  @Value("${messaging.email.from-name:Stock Kart}")
  private String fromName;

  @Value("${messaging.email.signup-otp.api-key:}")
  private String signupOtpApiKey;

  @Value("${messaging.email.signup-otp.from-email:}")
  private String signupOtpFromEmail;

  @Value("${messaging.email.signup-otp.from-name:}")
  private String signupOtpFromName;

  @Value("${messaging.email.login-alert.api-key:}")
  private String loginAlertApiKey;

  @Value("${messaging.email.login-alert.from-email:}")
  private String loginAlertFromEmail;

  @Value("${messaging.email.login-alert.from-name:}")
  private String loginAlertFromName;

  @Value("${messaging.email.broker.api-key:}")
  private String brokerApiKey;

  @Value("${messaging.email.broker.from-email:}")
  private String brokerFromEmail;

  @Value("${messaging.email.broker.from-name:}")
  private String brokerFromName;

  @Value("${messaging.email.customer-otp.api-key:}")
  private String customerOtpApiKey;

  @Value("${messaging.email.customer-otp.from-email:}")
  private String customerOtpFromEmail;

  @Value("${messaging.email.customer-otp.from-name:}")
  private String customerOtpFromName;

  private record Route(Resend client, String from) {}

  private final Map<EmailSender, Route> routes = new EnumMap<>(EmailSender.class);

  @PostConstruct
  void init() {
    routes.clear();
    add(EmailSender.DEFAULT, apiKey, fromEmail, fromName);
    add(EmailSender.SIGNUP_OTP, signupOtpApiKey, signupOtpFromEmail, signupOtpFromName);
    add(EmailSender.LOGIN_ALERT, loginAlertApiKey, loginAlertFromEmail, loginAlertFromName);
    add(EmailSender.BROKER, brokerApiKey, brokerFromEmail, brokerFromName);
    add(EmailSender.CUSTOMER_OTP, customerOtpApiKey, customerOtpFromEmail, customerOtpFromName);
    if (!routes.containsKey(EmailSender.CUSTOMER_OTP) && routes.containsKey(EmailSender.DEFAULT)) {
      routes.put(EmailSender.CUSTOMER_OTP, routes.get(EmailSender.DEFAULT));
    }
    // sign-up codes keep working on the default account until they get their own
    if (!routes.containsKey(EmailSender.SIGNUP_OTP) && routes.containsKey(EmailSender.DEFAULT)) {
      routes.put(EmailSender.SIGNUP_OTP, routes.get(EmailSender.DEFAULT));
    }
    if (!routes.containsKey(EmailSender.DEFAULT)) {
      log.warn("Resend API key not configured - email adapter will fail");
    }
    log.info("Email senders ready: {}", routes.entrySet().stream()
        .map(e -> e.getValue() == routes.get(EmailSender.DEFAULT) && e.getKey() != EmailSender.DEFAULT
            ? e.getKey() + "->DEFAULT" : e.getKey().toString())
        .toList());
  }

  private void add(EmailSender sender, String key, String email, String name) {
    if (key == null || key.isBlank()) {
      return;
    }
    if (email == null || email.isBlank()) {
      log.warn("Email sender {} has an API key but no from-address - sender skipped", sender);
      return;
    }
    // a sender without its own name shows the main sender's name, never " <x@y>"
    String shown = name == null || name.isBlank() ? fromName : name;
    String from = shown == null || shown.isBlank() ? email : shown + " <" + email + ">";
    routes.put(sender, new Route(new Resend(key), from));
  }

  /** True when this sender has settings to send with. */
  public boolean has(EmailSender sender) {
    return routes.containsKey(sender == null ? EmailSender.DEFAULT : sender);
  }

  String fromFor(EmailSender sender) {
    Route r = routes.get(sender == null ? EmailSender.DEFAULT : sender);
    return r == null ? null : r.from();
  }

  @Override
  public SendResult send(OutboundMessage message) {
    EmailSender sender = message.getSender() == null ? EmailSender.DEFAULT : message.getSender();
    Route route = routes.get(sender);
    if (route == null) {
      return SendResult.failure("No email settings for sender " + sender);
    }

    try {
      String to = message.getRecipient();
      String subject = message.getSubject();
      String html = resolveBody(message);

      if (html == null || html.isBlank()) {
        return SendResult.failure("Email body is empty");
      }

      CreateEmailOptions.Builder builder = CreateEmailOptions.builder()
          .from(route.from())
          .to(to)
          .subject(subject != null ? subject : "Notification")
          .html(html);
      List<Attachment> files = attachments(message);
      if (!files.isEmpty()) {
        builder.attachments(files);
      }
      CreateEmailOptions params = builder.build();

      CreateEmailResponse response = route.client().emails().send(params);

      if (response != null && response.getId() != null) {
        return SendResult.success(response.getId());
      }
      return SendResult.failure("Resend returned no message ID");

    } catch (ResendException e) {
      // message id only: the recipient address is personal data and stays out of logs
      log.warn("Resend send failed for message {}: {}", message.getId(), e.getMessage());
      return SendResult.failure(e.getMessage());
    } catch (Exception e) {
      log.error("Unexpected error sending email for message {}: {}", message.getId(),
          e.getMessage(), e);
      return SendResult.failure(e.getMessage());
    }
  }

  /** Resend takes each file as base64 content plus a file name and content type. */
  static List<Attachment> attachments(OutboundMessage message) {
    if (message.getAttachments() == null) {
      return List.of();
    }
    List<Attachment> out = new ArrayList<>();
    for (OutboundMessage.Attachment a : message.getAttachments()) {
      if (a == null || a.getBase64() == null || a.getBase64().isBlank()) {
        continue;
      }
      out.add(Attachment.builder()
          .fileName(a.getFileName())
          .contentType(a.getContentType())
          .content(a.getBase64())
          .build());
    }
    return out;
  }

  private String resolveBody(OutboundMessage message) {
    String body = message.getBody();
    Map<String, Object> vars = message.getTemplateVariables();

    if (vars != null && !vars.isEmpty() && body != null) {
      Map<String, Object> stringVars = vars.entrySet().stream()
          .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue() != null ? e.getValue().toString() : ""));
      return MessagingUtils.resolveTemplate(body, stringVars);
    }
    return body;
  }

  @Override
  public com.inventory.notifications.domain.model.MessageChannel getChannel() {
    return com.inventory.notifications.domain.model.MessageChannel.EMAIL;
  }
}
