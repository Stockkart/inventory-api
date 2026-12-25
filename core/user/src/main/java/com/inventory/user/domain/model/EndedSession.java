package com.inventory.user.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A login session the server ended on purpose, kept only so the ended token's next request can be
 * told why it is refused (team-app-fixes R7.2). Only the SHA-256 of the token is stored, as the id,
 * so the lookup on a refused token is a primary-key read and needs no other index.
 *
 * <p>Bounded: one login ends at most {@link UserAccount#MAX_LIVE_TOKENS} sessions, and a row is
 * worthless once the token it names would have expired anyway, so {@link #expiresAt} is that
 * token's own expiry (at most 7 days). Readers check {@link #expiresAt};
 * {@code ExpiredTokenCleanupJob} removes expired rows nightly, and an optional TTL index on {@code
 * expiresAt} (created by hand, AGENTS.md P4) removes them sooner.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "ended_sessions")
public class EndedSession {

  /** Why a session was ended; the {@code details.reason} of the 401. */
  public static final String SIGNED_IN_ELSEWHERE = "SIGNED_IN_ELSEWHERE";

  /** SHA-256 (hex) of the ended access token. */
  @Id private String tokenHash;
  private String userId;
  private String reason;
  private Instant endedAt;
  private Instant expiresAt;

  public boolean isExpired(Instant now) {
    return expiresAt == null || !expiresAt.isAfter(now);
  }
}
