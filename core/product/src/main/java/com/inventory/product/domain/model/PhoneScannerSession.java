package com.inventory.product.domain.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A phone paired with one computer's Scan & Sell for one shift (spec phone-scanner). The phone
 * never signs in: it holds a random token for this session only, and only its SHA-256 hash is
 * stored here. Scans wait in {@link #scans} until the computer reads them.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "phone_scanner_sessions")
public class PhoneScannerSession {

  @Id private String id;
  private String shopId;
  /** The user who opened the session on the computer. */
  private String userId;

  private Instant createdAt;
  private Instant updatedAt;
  /** The end of the shift: {@code createdAt} + 12 hours. */
  private Instant expiresAt;
  /** "Disconnect phone", or replaced by a new session on the same computer. Null = live. */
  private Instant endedAt;

  /** The open pairing: hash of the QR secret, the 6-digit code, and when both stop working. */
  private String pairSecretHash;
  private String pairCode;
  private Instant pairExpiresAt;

  /** The connected phone's token hash; a new phone's claim replaces it. Null = no phone yet. */
  private String deviceTokenHash;
  private Instant phoneConnectedAt;

  /** The last time the computer read its scans; the phone shows "not connected" when stale. */
  private Instant computerSeenAt;

  /** Number of the newest scan; scans are numbered 1, 2, 3 ... */
  private long scanSeq;
  /** The newest scans, at most {@code PhoneScannerService.MAX_KEPT_SCANS}, oldest first. */
  private List<Scan> scans = new ArrayList<>();

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Scan {
    private long seq;
    private String barcode;
    /** The shop's product with this barcode at scan time; null when the shop has none. */
    private String productName;
    private Instant at;
  }
}
