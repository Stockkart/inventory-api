package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.domain.model.UserToken;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * guided-tour R4.2 to R4.4 against a real MongoDB: the seen list is the only thing written, for
 * the one account, at most 50 ids.
 *
 * <pre>
 *   docker run -d --rm --name stockkart-test-mongo -p 127.0.0.1:27018:27017 --tmpfs /data/db mongo:7
 *   mvn -pl core/user -am test -Dtest='GuideSeenIT' -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dstockkart.test.mongo.uri=mongodb://localhost:27018/stockkart_test
 * </pre>
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class GuideSeenIT {

  private static MongoClient client;
  private static MongoTemplate template;
  private static UserAccountRepository users;
  private static GuideSeenService service;
  private static AuthCache cache;

  private String userId;
  private String otherId;

  @BeforeAll
  static void connect() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    String db = uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0];
    template = new MongoTemplate(client, db);
    users = new MongoRepositoryFactory(template).getRepository(UserAccountRepository.class);
    cache = new AuthCache(true, 60, 1000);
    service = new GuideSeenService();
    ReflectionTestUtils.setField(service, "mongoTemplate", template);
    ReflectionTestUtils.setField(service, "authCache", cache);
  }

  @AfterAll
  static void close() {
    if (client != null) {
      client.close();
    }
  }

  @BeforeEach
  void seed() {
    template.getDb().getCollection("users").drop();
    cache.clear();
    userId = users.save(account("asha@example.com", "token-asha")).getUserId();
    otherId = users.save(account("ravi@example.com", "token-ravi")).getUserId();
  }

  private static UserAccount account(String email, String accessToken) {
    UserAccount a = new UserAccount();
    a.setName(email);
    a.setEmail(email);
    a.setRole(UserRole.OWNER);
    a.setShopId("shop-1");
    a.setPassword("{bcrypt}hash-of-" + email);
    a.setActive(true);
    a.setCreatedAt(Instant.parse("2026-12-01T00:00:00Z"));
    a.setUpdatedAt(Instant.parse("2026-12-01T00:00:00Z"));
    a.setTokens(new ArrayList<>(List.of(new UserToken(accessToken, "refresh-" + accessToken, "device-1",
        Instant.parse("2026-12-10T00:00:00Z"), Instant.parse("2099-01-01T00:00:00Z")))));
    return a;
  }

  private Document raw(String id) {
    return template.getDb().getCollection("users").find(new Document("_id", new ObjectId(id))).first();
  }

  @Test
  void addsTheIdAndLeavesEverythingElseOnTheAccountAsItWas() {
    Document before = raw(userId);

    List<String> seen = service.markSeen(userId, "scan-sell");

    assertThat(seen).containsExactly("scan-sell");
    Document after = raw(userId);
    assertThat(after.getList("seenGuides", String.class)).containsExactly("scan-sell");
    // sessions, password and every other field are byte-for-byte what they were
    after.remove("seenGuides");
    before.remove("seenGuides");
    assertThat(after).isEqualTo(before);
    assertThat(after.getList("tokens", Document.class)).hasSize(1);
    assertThat(users.findById(userId).orElseThrow().getSeenGuides()).containsExactly("scan-sell");
  }

  @Test
  void anotherAccountIsNotTouched() {
    Document otherBefore = raw(otherId);

    service.markSeen(userId, "scan-sell");

    assertThat(raw(otherId)).isEqualTo(otherBefore);
    assertThat(users.findById(otherId).orElseThrow().getSeenGuides()).isEmpty();
  }

  @Test
  void theSameIdTwiceIsListedOnce() {
    service.markSeen(userId, "scan-sell");
    service.markSeen(userId, "product-entry");

    List<String> seen = service.markSeen(userId, "scan-sell");

    assertThat(seen).containsExactly("scan-sell", "product-entry");
  }

  @Test
  void theFiftyFirstIdIsRefusedButAListedOneStillAnswers() {
    for (int i = 0; i < GuideSeenService.MAX_SEEN_GUIDES; i++) {
      service.markSeen(userId, "guide-" + i);
    }

    assertThatThrownBy(() -> service.markSeen(userId, "guide-50")).isInstanceOf(ValidationException.class);
    assertThat(service.markSeen(userId, "guide-7")).hasSize(GuideSeenService.MAX_SEEN_GUIDES);
    assertThat(raw(userId).getList("seenGuides", String.class))
        .hasSize(GuideSeenService.MAX_SEEN_GUIDES)
        .doesNotContain("guide-50");
  }

  @Test
  void anUnknownAccountIsRefusedAndNothingIsCreated() {
    String missing = new ObjectId().toHexString();

    assertThatThrownBy(() -> service.markSeen(missing, "scan-sell")).isInstanceOf(AuthenticationException.class);
    assertThat(template.getDb().getCollection("users").countDocuments()).isEqualTo(2);
  }

  @Test
  void theNextRequestOfTheSameSessionSeesTheNewList() {
    TokenValidationService tokens = new TokenValidationService();
    ReflectionTestUtils.setField(tokens, "userAccountRepository", users);
    ReflectionTestUtils.setField(tokens, "authCache", cache);
    assertThat(tokens.validateToken("token-asha").getSeenGuides()).isEmpty(); // now cached

    service.markSeen(userId, "scan-sell");

    assertThat(tokens.validateToken("token-asha").getSeenGuides()).containsExactly("scan-sell");
    // and again, this time from the cache's copy
    assertThat(tokens.validateToken("token-asha").getSeenGuides()).containsExactly("scan-sell");
  }
}
