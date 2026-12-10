package com.inventory.user.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A web sign-up waiting for its e-mail code. Holds what the account is made from once the code is
 * right; only hashes of the code and the password are stored. One per (normalised) e-mail: the
 * owner script makes {@code email} unique and {@code expiresAt} a TTL.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = SignupOtp.COLLECTION)
public class SignupOtp {

  public static final String COLLECTION = "signup_otps";

  @Id
  private String id;
  private String email;
  private String otpHash;
  private String passwordHash;
  private String name;
  private String phone;
  private String shopId;
  private UserRole role;
  /** Guesses taken against the current code; a resend sets it back to 0. */
  private int attempts;
  private Instant lastSentAt;
  /** Readers must check it too: the TTL index removes the row only some time after. */
  private Instant expiresAt;
}
