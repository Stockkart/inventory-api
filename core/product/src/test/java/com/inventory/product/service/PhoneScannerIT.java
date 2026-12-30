package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.inventory.common.event.ShopSignals;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.domain.model.PhoneScannerSession;
import com.inventory.product.domain.repository.PhoneScannerSessionRepository;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.ClaimPhoneScannerRequest;
import com.inventory.product.rest.dto.response.PhoneScanResultResponse;
import com.inventory.product.rest.dto.response.PhoneScannerClaimResponse;
import com.inventory.product.rest.dto.response.PhoneScannerPairingResponse;
import com.inventory.product.rest.dto.response.PhoneScannerScansResponse;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The phone scanner against a real MongoDB: one-time pairing, numbering and order of scans under
 * concurrency, the 50-scan cap, and that a replaced or disconnected phone is refused.
 *
 * <pre>
 *   docker run -d --rm --name stockkart-test-mongo -p 27018:27017 --tmpfs /data/db mongo:7
 *   mvn -pl core/product -am test -Dtest='PhoneScannerIT' -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dstockkart.test.mongo.uri=mongodb://localhost:27018/stockkart_test
 * </pre>
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class PhoneScannerIT {

  private static final String SHOP = "scan-shop";
  private static final String OTHER_SHOP = "other-shop";

  private static MongoClient client;
  private static MongoTemplate template;
  private static PhoneScannerService service;
  private static final MutableClock CLOCK = new MutableClock();
  private static final List<String> SIGNALS = new ArrayList<>();

  @BeforeAll
  static void setUp() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    String db = uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0] + "_phone_scanner";
    template = new MongoTemplate(client, db);
    template.getDb().drop();
    MongoRepositoryFactory factory = new MongoRepositoryFactory(template);
    service =
        new PhoneScannerService(
            factory.getRepository(PhoneScannerSessionRepository.class),
            factory.getRepository(ProductRepository.class),
            factory.getRepository(ShopRepository.class),
            template,
            new PhoneScannerRateLimiter(),
            mock(MetricsWrapper.class));
    service.clock = CLOCK;
    ReflectionTestUtils.setField(service, "clientUrl", "https://stockkart.co.in,app://stockkart");
    ShopSignals signals = (shopId, name) -> SIGNALS.add(shopId + ":" + name);
    ReflectionTestUtils.setField(service, "shopSignals", signals);

    template.getCollection("shops").insertOne(new Document("_id", SHOP).append("name", "Ali Store"));
    template.getCollection("product")
        .insertOne(new Document("shopId", SHOP).append("barcode", "8901262010016").append("name", "Amul Butter"));
    template.getCollection("product")
        .insertOne(new Document("shopId", OTHER_SHOP).append("barcode", "8901058000290").append("name", "Tata Salt"));
  }

  @AfterAll
  static void tearDown() {
    if (template != null) {
      template.getDb().drop();
    }
    if (client != null) {
      client.close();
    }
  }

  @BeforeEach
  void reset() {
    CLOCK.now = Instant.parse("2026-12-20T04:00:00Z");
    SIGNALS.clear();
    template.getCollection("phone_scanner_sessions").deleteMany(new Document());
  }

  private static String secretOf(PhoneScannerPairingResponse pairing) {
    return pairing.pairUrl().substring(pairing.pairUrl().indexOf("#p=") + 3);
  }

  @Test
  void theQrLinkConnectsOnceAndScansArriveInOrderWithProductNames() {
    PhoneScannerPairingResponse pairing = service.createSession(SHOP, "user-1", null);
    assertThat(pairing.pairUrl()).startsWith("https://stockkart.co.in/m/scan#p=");
    assertThat(pairing.pairCode()).matches("\\d{6}");
    assertThat(pairing.expiresAt()).isEqualTo(CLOCK.now.plus(Duration.ofHours(12)));

    PhoneScannerClaimResponse claim = service.claim(new ClaimPhoneScannerRequest(secretOf(pairing), null), "1.1.1.1");
    assertThat(claim.shopName()).isEqualTo("Ali Store");
    assertThat(SIGNALS).containsExactly(SHOP + ":PHONE_SCANNER");

    // The same link a second time is refused: the pairing is spent.
    assertThatThrownBy(() -> service.claim(new ClaimPhoneScannerRequest(secretOf(pairing), null), "1.1.1.1"))
        .isInstanceOf(ValidationException.class);

    PhoneScanResultResponse first = service.addScan(claim.deviceToken(), " 8901262010016 ");
    assertThat(first.productName()).isEqualTo("Amul Butter");
    assertThat(first.seq()).isEqualTo(1);
    assertThat(first.computerOnline()).isFalse();
    // Another shop's product is not this shop's.
    PhoneScanResultResponse second = service.addScan(claim.deviceToken(), "8901058000290");
    assertThat(second.productName()).isNull();
    PhoneScanResultResponse third = service.addScan(claim.deviceToken(), "$scanSeq");
    assertThat(third.barcode()).isEqualTo("$scanSeq");

    PhoneScannerScansResponse all = service.scans(SHOP, pairing.sessionId(), 0);
    assertThat(all.active()).isTrue();
    assertThat(all.phoneConnected()).isTrue();
    assertThat(all.pairExpiresAt()).isNull();
    assertThat(all.lastSeq()).isEqualTo(3);
    assertThat(all.scans())
        .extracting(PhoneScannerScansResponse.PhoneScanDto::barcode)
        .containsExactly("8901262010016", "8901058000290", "$scanSeq");
    assertThat(service.scans(SHOP, pairing.sessionId(), 2).scans())
        .extracting(PhoneScannerScansResponse.PhoneScanDto::seq)
        .containsExactly(3L);

    // Reading scans marks the computer as listening.
    assertThat(service.addScan(claim.deviceToken(), "8901262010016").computerOnline()).isTrue();
    CLOCK.now = CLOCK.now.plusSeconds(31);
    assertThat(service.status(claim.deviceToken()).computerOnline()).isFalse();
  }

  @Test
  void theCodeConnectsAndAWrongOrExpiredCodeIsRefused() {
    PhoneScannerPairingResponse pairing = service.createSession(SHOP, "user-1", null);
    String wrong = pairing.pairCode().equals("000000") ? "000001" : "000000";
    assertThatThrownBy(() -> service.claim(new ClaimPhoneScannerRequest(null, wrong), "2.2.2.2"))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.claim(new ClaimPhoneScannerRequest(null, "12ab56"), "2.2.2.2"))
        .isInstanceOf(ValidationException.class);

    CLOCK.now = CLOCK.now.plus(Duration.ofMinutes(11));
    assertThatThrownBy(() -> service.claim(new ClaimPhoneScannerRequest(null, pairing.pairCode()), "2.2.2.2"))
        .isInstanceOf(ValidationException.class);
    assertThat(service.scans(SHOP, pairing.sessionId(), 0).pairExpiresAt()).isNull();

    PhoneScannerPairingResponse fresh = service.newPairing(SHOP, pairing.sessionId());
    assertThat(fresh.sessionId()).isEqualTo(pairing.sessionId());
    PhoneScannerClaimResponse claim = service.claim(new ClaimPhoneScannerRequest(null, fresh.pairCode()), "2.2.2.2");
    assertThat(service.status(claim.deviceToken()).shopName()).isEqualTo("Ali Store");
  }

  @Test
  void aSecondPhoneReplacesTheFirst() {
    PhoneScannerPairingResponse pairing = service.createSession(SHOP, "user-1", null);
    String firstPhone = service.claim(new ClaimPhoneScannerRequest(secretOf(pairing), null), "3.3.3.3").deviceToken();
    PhoneScannerPairingResponse again = service.newPairing(SHOP, pairing.sessionId());
    // Until the new phone connects, the old one keeps working.
    service.addScan(firstPhone, "111");
    String secondPhone = service.claim(new ClaimPhoneScannerRequest(secretOf(again), null), "3.3.3.3").deviceToken();

    assertThatThrownBy(() -> service.addScan(firstPhone, "222")).isInstanceOf(AuthenticationException.class);
    assertThat(service.addScan(secondPhone, "333").seq()).isEqualTo(2);
  }

  @Test
  void disconnectingReplacingOrTheEndOfTheShiftStopsThePhone() {
    PhoneScannerPairingResponse pairing = service.createSession(SHOP, "user-1", null);
    String phone = service.claim(new ClaimPhoneScannerRequest(secretOf(pairing), null), "4.4.4.4").deviceToken();
    service.endSession(SHOP, pairing.sessionId());
    assertThatThrownBy(() -> service.addScan(phone, "111")).isInstanceOf(AuthenticationException.class);
    assertThatThrownBy(() -> service.status(phone)).isInstanceOf(AuthenticationException.class);
    assertThat(service.scans(SHOP, pairing.sessionId(), 0).active()).isFalse();
    assertThatThrownBy(() -> service.newPairing(SHOP, pairing.sessionId()))
        .isInstanceOf(ResourceNotFoundException.class);

    PhoneScannerPairingResponse second = service.createSession(SHOP, "user-1", null);
    String phone2 = service.claim(new ClaimPhoneScannerRequest(secretOf(second), null), "4.4.4.4").deviceToken();
    PhoneScannerPairingResponse third = service.createSession(SHOP, "user-1", second.sessionId());
    assertThatThrownBy(() -> service.addScan(phone2, "111")).isInstanceOf(AuthenticationException.class);
    // The replacing session's QR is still open.
    assertThat(service.scans(SHOP, third.sessionId(), 0).pairExpiresAt()).isNotNull();

    String phone3 = service.claim(new ClaimPhoneScannerRequest(secretOf(third), null), "4.4.4.4").deviceToken();
    CLOCK.now = CLOCK.now.plus(Duration.ofHours(12)).plusSeconds(1);
    assertThatThrownBy(() -> service.addScan(phone3, "111")).isInstanceOf(AuthenticationException.class);
  }

  @Test
  void anotherShopCannotReadOrEndTheSession() {
    PhoneScannerPairingResponse pairing = service.createSession(SHOP, "user-1", null);
    assertThatThrownBy(() -> service.scans(OTHER_SHOP, pairing.sessionId(), 0))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.newPairing(OTHER_SHOP, pairing.sessionId()))
        .isInstanceOf(ResourceNotFoundException.class);
    service.endSession(OTHER_SHOP, pairing.sessionId());
    service.createSession(OTHER_SHOP, "user-2", pairing.sessionId());
    assertThat(service.scans(SHOP, pairing.sessionId(), 0).active()).isTrue();
  }

  @Test
  void parallelScansGetDistinctNumbersInStoredOrderAndOnlyTheLast50AreKept() throws Exception {
    PhoneScannerPairingResponse pairing = service.createSession(SHOP, "user-1", null);
    String phone = service.claim(new ClaimPhoneScannerRequest(secretOf(pairing), null), "5.5.5.5").deviceToken();
    ExecutorService pool = Executors.newFixedThreadPool(8);
    try {
      List<Future<PhoneScanResultResponse>> futures = new ArrayList<>();
      for (int i = 0; i < 60; i++) {
        String code = "code-" + i;
        futures.add(pool.submit(() -> service.addScan(phone, code)));
      }
      for (Future<PhoneScanResultResponse> f : futures) {
        f.get();
      }
    } finally {
      pool.shutdownNow();
    }
    PhoneScannerScansResponse all = service.scans(SHOP, pairing.sessionId(), 0);
    assertThat(all.lastSeq()).isEqualTo(60);
    assertThat(all.scans()).hasSize(50);
    assertThat(all.scans())
        .extracting(PhoneScannerScansResponse.PhoneScanDto::seq)
        .containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(11, 60).boxed().toList());
    PhoneScannerSession stored = template.findById(pairing.sessionId(), PhoneScannerSession.class);
    assertThat(stored).isNotNull();
    assertThat(stored.getDeviceTokenHash()).isNotEqualTo(phone).hasSize(64);
  }

  private static final class MutableClock extends Clock {
    private Instant now = Instant.EPOCH;

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
