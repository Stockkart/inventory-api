package com.inventory.loyalty.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A join code waiting at one shop's counter. The id is purpose, shop and email, so a code asked for
 * one shop or purpose never answers another. Only the code's hash is stored.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = CounterCode.COLLECTION)
public class CounterCode {

  public static final String COLLECTION = "loyalty_codes";

  @Id
  private String id;
  private String otpHash;
  private String name;
  private String phone;
  /** Guesses taken against the current code; a resend sets it back to 0. */
  private int attempts;
  private Instant lastSentAt;
  /** Readers must check it too: the TTL index removes the row only some time after. */
  private Instant expiresAt;
}
