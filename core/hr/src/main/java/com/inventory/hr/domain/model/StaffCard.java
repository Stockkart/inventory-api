package com.inventory.hr.domain.model;

import java.time.Instant;
import lombok.Data;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The current printed QR card of one employee, kept apart from the employee record because it holds
 * a secret. One document per employee ({@code _id} = employee id), so it is always read by key and
 * replacing the card cancels the old one. The secret is readable, unlike a pairing code, so the
 * same card can be printed again; on its own it lets nobody in, because a signed-in manager has to
 * scan it. Never in a response other than the card itself, never logged or audited.
 */
@Data
@Document(collection = "hr_staff_cards")
public class StaffCard {
  /** The employee's id. */
  @Id private String id;
  private String shopId;
  @ToString.Exclude private String secret;
  private Instant createdAt;
  /** When a lost card was last replaced; null = never. */
  private Instant replacedAt;
}
