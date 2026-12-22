package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.inventory.common.exception.ValidationException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

/**
 * The claim is one conditional write, and only a real MongoDB can show it holds: the filter's
 * {@code $expr}, the pipeline update and {@code $$NOW} are server behaviour. This runs against a
 * MongoDB on localhost:27017 (the project's docker one) in a throwaway database, and is skipped
 * when none answers, so a machine or CI job without one is not failed by it.
 */
class CafeStockHoldServiceMongoTest {

  private static final String SHOP = "shop-1";
  private static final String LOT = "lot-cake";

  private MongoClient client;
  private MongoTemplate template;
  private CafeStockHoldService holds;
  private String dbName;

  @BeforeEach
  void connect() {
    MongoClient probe = null;
    try {
      probe =
          MongoClients.create("mongodb://localhost:27017/?serverSelectionTimeoutMS=800&connectTimeoutMS=800");
      probe.getDatabase("admin").runCommand(new Document("ping", 1));
    } catch (RuntimeException e) {
      if (probe != null) {
        probe.close();
      }
      assumeTrue(false, "no MongoDB on localhost:27017");
    }
    client = probe;
    dbName = "sk_holds_test_" + UUID.randomUUID().toString().replace("-", "");
    template = new MongoTemplate(client, dbName);
    holds = new CafeStockHoldService(template);
  }

  @AfterEach
  void drop() {
    if (client != null) {
      client.getDatabase(dbName).drop();
      client.close();
    }
  }

  private static Instant in(long minutes) {
    return Instant.now().plusSeconds(minutes * 60);
  }

  private int liveHeld() {
    return holds.liveHeldByLot(SHOP, List.of(LOT)).getOrDefault(LOT, 0);
  }

  @Test
  void aFirstOrderBiggerThanTheStockIsSoldOutAndHoldsNothing() {
    assertFalse(holds.claim(SHOP, LOT, "o1", 3, 2, in(5)));
    assertEquals(0, liveHeld());
    assertEquals(
        List.of(),
        template.getCollection("cafe_stock_holds").find().first().get("holds", List.class));
  }

  @Test
  void anOrderThatFitsHoldsItsUnits() {
    assertTrue(holds.claim(SHOP, LOT, "o1", 2, 2, in(5)));
    assertEquals(2, liveHeld());
  }

  @Test
  void aSecondClaimThatDoesNotFitIsSoldOutNotADatabaseError() {
    assertTrue(holds.claim(SHOP, LOT, "o1", 1, 1, in(5)));
    assertFalse(holds.claim(SHOP, LOT, "o2", 1, 1, in(5)));
    assertEquals(1, liveHeld());
  }

  @Test
  void twoPhonesRacingForTheLastUnitGetExactlyOne() throws Exception {
    int rounds = 25;
    for (int round = 0; round < rounds; round++) {
      String lot = "lot-race-" + round;
      CountDownLatch go = new CountDownLatch(1);
      ExecutorService pool = Executors.newFixedThreadPool(2);
      try {
        Callable<Boolean> a = () -> { go.await(); return holds.claim(SHOP, lot, "A", 1, 1, in(5)); };
        Callable<Boolean> b = () -> { go.await(); return holds.claim(SHOP, lot, "B", 1, 1, in(5)); };
        Future<Boolean> fa = pool.submit(a);
        Future<Boolean> fb = pool.submit(b);
        go.countDown();
        int winners = (fa.get() ? 1 : 0) + (fb.get() ? 1 : 0);
        assertEquals(1, winners, "round " + round);
        assertEquals(1, holds.liveHeldByLot(SHOP, List.of(lot)).get(lot));
      } finally {
        pool.shutdownNow();
      }
    }
  }

  @Test
  void anExpiredEntryNoLongerCountsAndTheNextClaimDropsIt() {
    assertTrue(holds.claim(SHOP, LOT, "old", 2, 2, Instant.now().plusSeconds(1)));
    sleep(1500);
    assertEquals(0, liveHeld());
    assertTrue(holds.claim(SHOP, LOT, "fresh", 2, 2, in(5)));
    List<?> entries =
        template.getCollection("cafe_stock_holds").find().first().get("holds", List.class);
    assertEquals(1, entries.size(), "the dead entry was dropped by the claim");
  }

  @Test
  void theSameOrderClaimingAgainReplacesItsEntryInsteadOfAddingToIt() {
    assertTrue(holds.claim(SHOP, LOT, "o1", 2, 2, in(5)));
    assertTrue(holds.claim(SHOP, LOT, "o1", 2, 2, in(5)));
    assertEquals(2, liveHeld());
  }

  @Test
  void releaseGivesTheUnitsBackSoAnotherOrderCanTakeThem() {
    assertTrue(holds.claim(SHOP, LOT, "o1", 1, 1, in(5)));
    holds.release(SHOP, LOT, "o1");
    assertEquals(0, liveHeld());
    assertTrue(holds.claim(SHOP, LOT, "o2", 1, 1, in(5)));
  }

  @Test
  void anExpiredHoldCannotBeRevivedWithoutTheStockCheck() {
    assertTrue(holds.claim(SHOP, LOT, "late", 1, 1, Instant.now().plusSeconds(1)));
    sleep(1500);
    assertTrue(holds.claim(SHOP, LOT, "other", 1, 1, in(5))); // sold meanwhile
    assertFalse(holds.claim(SHOP, LOT, "late", 1, 1, in(5)), "re-claim re-checks stock");
    assertEquals(1, liveHeld());
  }

  @Test
  void aClaimWithAPastExpiryIsRejectedAndHoldsNothing() {
    assertThrows(ValidationException.class, () -> holds.claim(SHOP, LOT, "o1", 1, 5, Instant.now().minusSeconds(5)));
    assertEquals(0, liveHeld());
  }

  @Test
  void readingAvailabilityNeverWrites() {
    assertTrue(holds.claim(SHOP, LOT, "o1", 1, 1, in(5)));
    Document before = template.getCollection("cafe_stock_holds").find().first();
    for (int i = 0; i < 5; i++) {
      holds.liveHeldByLot(SHOP, List.of(LOT));
    }
    assertEquals(before, template.getCollection("cafe_stock_holds").find().first());
  }

  @Test
  void aLotNobodyHoldsIsAbsentFromTheReadMap() {
    Map<String, Integer> held = holds.liveHeldByLot(SHOP, List.of("lot-none"));
    assertTrue(held.isEmpty());
  }

  @Test
  void lotsOfAnotherShopAreNotSeen() {
    assertTrue(holds.claim("shop-2", LOT, "o1", 1, 1, in(5)));
    assertEquals(0, liveHeld());
  }

  private static void sleep(long ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
