package com.inventory.product.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.event.ShopSignals;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.util.ClientUrls;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.domain.model.PhoneScannerSession;
import com.inventory.product.domain.model.Product;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.PhoneScannerSessionRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.ClaimPhoneScannerRequest;
import com.inventory.product.rest.dto.response.PhoneScanResultResponse;
import com.inventory.product.rest.dto.response.PhoneScannerClaimResponse;
import com.inventory.product.rest.dto.response.PhoneScannerPairingResponse;
import com.inventory.product.rest.dto.response.PhoneScannerScansResponse;
import com.inventory.product.rest.dto.response.PhoneScannerStatusResponse;
import com.inventory.product.utils.constants.ProductMetricsConstants;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.AggregationUpdate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * A phone used as the barcode scanner of one computer's Scan & Sell (spec phone-scanner).
 *
 * <p>The computer (signed in) opens a session and shows a QR link and a 6-digit code. The phone
 * (not signed in) trades either one, once, for its own random token, then sends barcodes with it.
 * Each scan is numbered and kept in the session; the shop's live stream gets a name-only {@link
 * ShopSignals#PHONE_SCANNER} signal and the computer reads the scans through its own API.
 */
@Slf4j
@Service
public class PhoneScannerService {

  /** One shift. */
  static final Duration SESSION_LENGTH = Duration.ofHours(12);
  /** How long a QR / code works before the computer must show a new one. */
  static final Duration PAIRING_LENGTH = Duration.ofMinutes(10);
  /** The computer reads every 10 seconds; three missed reads mean Scan & Sell is not open. */
  static final Duration COMPUTER_ONLINE_WINDOW = Duration.ofSeconds(30);
  /** Scans kept per session; the computer reads them within seconds, so this is plenty. */
  static final int MAX_KEPT_SCANS = 50;
  static final int MAX_BARCODE_LENGTH = 64;

  static final String COLLECTION = "phone_scanner_sessions";
  static final String NOT_CONNECTED =
      "This phone is not connected. Scan the QR code on the computer again.";
  static final String SESSION_ENDED = "This phone scanner session has ended. Start a new one.";

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final int CODE_ATTEMPTS = 10;

  private final PhoneScannerSessionRepository repository;
  private final ProductRepository productRepository;
  private final ShopRepository shopRepository;
  private final MongoTemplate mongoTemplate;
  private final PhoneScannerRateLimiter rateLimiter;
  private final MetricsWrapper metrics;

  @Autowired(required = false)
  private ShopSignals shopSignals;

  @Value("${client.url}")
  private String clientUrl;

  Clock clock = Clock.systemUTC();

  public PhoneScannerService(
      PhoneScannerSessionRepository repository,
      ProductRepository productRepository,
      ShopRepository shopRepository,
      MongoTemplate mongoTemplate,
      PhoneScannerRateLimiter rateLimiter,
      MetricsWrapper metrics) {
    this.repository = repository;
    this.productRepository = productRepository;
    this.shopRepository = shopRepository;
    this.mongoTemplate = mongoTemplate;
    this.rateLimiter = rateLimiter;
    this.metrics = metrics;
  }

  // ---------------------------------------------------------------- computer (signed in)

  /** A new session with an open pairing; the computer's previous session, if named, ends. */
  public PhoneScannerPairingResponse createSession(
      String shopId, String userId, String replacesSessionId) {
    requireShop(shopId);
    Instant now = clock.instant();
    if (StringUtils.hasText(replacesSessionId)) {
      end(shopId, replacesSessionId.trim(), now);
    }
    PhoneScannerSession session = new PhoneScannerSession();
    session.setShopId(shopId);
    session.setUserId(userId);
    session.setCreatedAt(now);
    session.setUpdatedAt(now);
    session.setExpiresAt(now.plus(SESSION_LENGTH));
    String secret = newSecret();
    session.setPairSecretHash(hash(secret));
    session.setPairCode(newPairCode(now));
    session.setPairExpiresAt(now.plus(PAIRING_LENGTH));
    session = repository.save(session);
    count("create");
    return pairing(session, secret);
  }

  /** A fresh QR / code for a live session ("Pair another phone", or the old code ran out). */
  public PhoneScannerPairingResponse newPairing(String shopId, String sessionId) {
    requireShop(shopId);
    Instant now = clock.instant();
    String secret = newSecret();
    Update update =
        new Update()
            .set("pairSecretHash", hash(secret))
            .set("pairCode", newPairCode(now))
            .set("pairExpiresAt", now.plus(PAIRING_LENGTH))
            .set("updatedAt", now);
    PhoneScannerSession session =
        mongoTemplate.findAndModify(
            liveSession(now).addCriteria(Criteria.where("_id").is(sessionId).and("shopId").is(shopId)),
            update,
            FindAndModifyOptions.options().returnNew(true),
            PhoneScannerSession.class,
            COLLECTION);
    if (session == null) {
      throw new ResourceNotFoundException(SESSION_ENDED);
    }
    count("pair");
    return pairing(session, secret);
  }

  /**
   * The session's state and the scans numbered above {@code afterSeq}, oldest first. Also records
   * that the computer is listening, which the phone shows.
   */
  public PhoneScannerScansResponse scans(String shopId, String sessionId, long afterSeq) {
    requireShop(shopId);
    PhoneScannerSession session =
        repository
            .findByIdAndShopId(sessionId, shopId)
            .orElseThrow(() -> new ResourceNotFoundException(SESSION_ENDED));
    Instant now = clock.instant();
    boolean active = isLive(session, now);
    if (active) {
      mongoTemplate.updateFirst(
          Query.query(Criteria.where("_id").is(session.getId())),
          new Update().set("computerSeenAt", now),
          COLLECTION);
    }
    List<PhoneScannerScansResponse.PhoneScanDto> newer = new ArrayList<>();
    if (session.getScans() != null) {
      for (PhoneScannerSession.Scan scan : session.getScans()) {
        if (scan.getSeq() > afterSeq) {
          newer.add(
              new PhoneScannerScansResponse.PhoneScanDto(
                  scan.getSeq(), scan.getBarcode(), scan.getProductName(), scan.getAt()));
        }
      }
    }
    Instant pairExpiresAt =
        session.getPairExpiresAt() != null && session.getPairExpiresAt().isAfter(now)
            ? session.getPairExpiresAt()
            : null;
    return new PhoneScannerScansResponse(
        session.getId(),
        active,
        active && session.getDeviceTokenHash() != null,
        session.getPhoneConnectedAt(),
        session.getExpiresAt(),
        active ? pairExpiresAt : null,
        session.getScanSeq(),
        newer);
  }

  /** "Disconnect phone": the phone's token stops working at once. Ending twice is fine. */
  public void endSession(String shopId, String sessionId) {
    requireShop(shopId);
    end(shopId, sessionId, clock.instant());
    count("end");
  }

  // ---------------------------------------------------------------- phone (not signed in)

  /**
   * Trades the QR secret or the 6-digit code, once, for this phone's token. A phone already
   * connected to the session is replaced (one phone per computer).
   */
  public PhoneScannerClaimResponse claim(ClaimPhoneScannerRequest request, String clientIp) {
    rateLimiter.checkClaim(clientIp);
    String secret = request == null ? null : trimToNull(request.pairSecret());
    String code = request == null ? null : trimToNull(request.pairCode());
    if (secret == null && (code == null || !code.matches("\\d{6}"))) {
      throw new ValidationException("Enter the 6-digit code shown on the computer.");
    }
    Instant now = clock.instant();
    Query query =
        liveSession(now)
            .addCriteria(
                (secret != null
                        ? Criteria.where("pairSecretHash").is(hash(secret))
                        : Criteria.where("pairCode").is(code))
                    .and("pairExpiresAt")
                    .gt(now));
    String deviceToken = newSecret();
    Update update =
        new Update()
            .set("deviceTokenHash", hash(deviceToken))
            .set("phoneConnectedAt", now)
            .set("updatedAt", now)
            .unset("pairSecretHash")
            .unset("pairCode")
            .unset("pairExpiresAt");
    PhoneScannerSession session =
        mongoTemplate.findAndModify(
            query, update, FindAndModifyOptions.options().returnNew(true), PhoneScannerSession.class, COLLECTION);
    if (session == null) {
      count("claim_refused");
      throw new ValidationException(
          secret != null
              ? "This QR code has expired or was already used. Show a new one on the computer."
              : "That code is wrong or has expired. Check the code on the computer.");
    }
    signal(session.getShopId());
    count("claim");
    return new PhoneScannerClaimResponse(deviceToken, shopName(session.getShopId()), session.getExpiresAt());
  }

  /** Adds one barcode to the session and says which product it is, for the phone's feedback. */
  public PhoneScanResultResponse addScan(String deviceToken, String rawBarcode) {
    String tokenHash = requireToken(deviceToken);
    rateLimiter.checkScan(tokenHash);
    String barcode = cleanBarcode(rawBarcode);
    Instant now = clock.instant();
    PhoneScannerSession current = liveByToken(tokenHash, now);
    String productName = productName(current.getShopId(), barcode);

    // One pipeline update: number the scan and append it in the same write, so two quick scans
    // can never share a number or be stored out of order. $literal keeps a barcode starting
    // with "$" from being read as a field path.
    Document scan =
        new Document("seq", "$scanSeq")
            .append("barcode", new Document("$literal", barcode))
            .append("productName", new Document("$literal", productName))
            .append("at", Date.from(now));
    AggregationUpdate update =
        AggregationUpdate.from(
            List.of(
                stage(
                    new Document(
                        "$set",
                        new Document(
                                "scanSeq",
                                new Document("$add", List.of(new Document("$ifNull", List.of("$scanSeq", 0)), 1)))
                            .append("updatedAt", Date.from(now)))),
                stage(
                    new Document(
                        "$set",
                        new Document(
                            "scans",
                            new Document(
                                "$slice",
                                List.of(
                                    new Document(
                                        "$concatArrays",
                                        List.of(new Document("$ifNull", List.of("$scans", List.of())), List.of(scan))),
                                    -MAX_KEPT_SCANS)))))));
    PhoneScannerSession saved =
        mongoTemplate.findAndModify(
            liveSession(now).addCriteria(Criteria.where("deviceTokenHash").is(tokenHash)),
            update,
            FindAndModifyOptions.options().returnNew(true),
            PhoneScannerSession.class,
            COLLECTION);
    if (saved == null) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, NOT_CONNECTED);
    }
    signal(saved.getShopId());
    count("scan");
    return new PhoneScanResultResponse(saved.getScanSeq(), barcode, productName, computerOnline(saved, now));
  }

  /** The phone's view; 401 once the session is over or another phone took it. */
  public PhoneScannerStatusResponse status(String deviceToken) {
    String tokenHash = requireToken(deviceToken);
    rateLimiter.checkStatus(tokenHash);
    Instant now = clock.instant();
    PhoneScannerSession session = liveByToken(tokenHash, now);
    return new PhoneScannerStatusResponse(
        shopName(session.getShopId()), session.getExpiresAt(), computerOnline(session, now));
  }

  // ---------------------------------------------------------------- helpers

  /** Printable ASCII only (what scanners emit), 1 to 64 characters, trimmed. */
  static String cleanBarcode(String raw) {
    String barcode = raw == null ? "" : raw.trim();
    if (barcode.isEmpty() || barcode.length() > MAX_BARCODE_LENGTH || !barcode.matches("[\\x20-\\x7E]+")) {
      throw new ValidationException("That barcode could not be read. Try again.");
    }
    return barcode;
  }

  static String hash(String secret) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(secret.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 missing", e);
    }
  }

  private static String newSecret() {
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /** Six digits not in use by another open pairing, so a typed code finds one session only. */
  private String newPairCode(Instant now) {
    for (int i = 0; i < CODE_ATTEMPTS; i++) {
      String code = String.format("%06d", RANDOM.nextInt(1_000_000));
      boolean taken =
          mongoTemplate.exists(
              Query.query(Criteria.where("pairCode").is(code).and("pairExpiresAt").gt(now)), COLLECTION);
      if (!taken) {
        return code;
      }
    }
    throw new IllegalStateException("No free pairing code after " + CODE_ATTEMPTS + " tries");
  }

  private PhoneScannerPairingResponse pairing(PhoneScannerSession session, String secret) {
    String pairUrl = ClientUrls.primary(clientUrl) + "/m/scan#p=" + secret;
    return new PhoneScannerPairingResponse(
        session.getId(), pairUrl, session.getPairCode(), session.getPairExpiresAt(), session.getExpiresAt());
  }

  private void end(String shopId, String sessionId, Instant now) {
    mongoTemplate.updateFirst(
        Query.query(Criteria.where("_id").is(sessionId).and("shopId").is(shopId).and("endedAt").is(null)),
        new Update()
            .set("endedAt", now)
            .set("updatedAt", now)
            .unset("pairSecretHash")
            .unset("pairCode")
            .unset("pairExpiresAt"),
        COLLECTION);
  }

  private static Query liveSession(Instant now) {
    return Query.query(Criteria.where("endedAt").is(null).and("expiresAt").gt(now));
  }

  private static boolean isLive(PhoneScannerSession session, Instant now) {
    return session.getEndedAt() == null && session.getExpiresAt() != null && session.getExpiresAt().isAfter(now);
  }

  private PhoneScannerSession liveByToken(String tokenHash, Instant now) {
    return repository
        .findByDeviceTokenHash(tokenHash)
        .filter(s -> isLive(s, now))
        .orElseThrow(() -> new AuthenticationException(ErrorCode.UNAUTHORIZED, NOT_CONNECTED));
  }

  private static String requireToken(String deviceToken) {
    String token = trimToNull(deviceToken);
    if (token == null) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, NOT_CONNECTED);
    }
    return hash(token);
  }

  private boolean computerOnline(PhoneScannerSession session, Instant now) {
    Instant seen = session.getComputerSeenAt();
    return seen != null && !seen.isBefore(now.minus(COMPUTER_ONLINE_WINDOW));
  }

  private String productName(String shopId, String barcode) {
    return productRepository.findAllByShopIdAndBarcode(shopId, barcode).stream()
        .map(Product::getName)
        .filter(StringUtils::hasText)
        .findFirst()
        .orElse(null);
  }

  private String shopName(String shopId) {
    return shopRepository.findById(shopId).map(Shop::getName).orElse(null);
  }

  private void signal(String shopId) {
    if (shopSignals != null) {
      shopSignals.signal(shopId, ShopSignals.PHONE_SCANNER);
    }
  }

  private void count(String operation) {
    metrics.record(
        ProductMetricsConstants.PHONE_SCANNER_TOTAL,
        1,
        "module",
        ProductMetricsConstants.MODULE,
        "operation",
        operation);
  }

  private static void requireShop(String shopId) {
    if (!StringUtils.hasText(shopId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Shop not found");
    }
  }

  private static String trimToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }

  private static AggregationOperation stage(Document raw) {
    return context -> raw;
  }
}
