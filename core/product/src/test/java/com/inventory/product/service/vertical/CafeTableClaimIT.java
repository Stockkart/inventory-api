package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.inventory.product.domain.model.CafeTable;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;

/**
 * Two takers of one table against a real MongoDB. Runs only with {@code
 * -Dstockkart.test.mongo.uri=…}; use a throwaway database, its {@code cafe_tables} is dropped.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CafeTableClaimIT {

  private static MongoClient client;
  private static MongoTemplate template;
  private static CafeTableClaim claim;

  @BeforeAll
  static void connect() {
    String uri = System.getProperty("stockkart.test.mongo.uri");
    client = MongoClients.create(uri);
    template = new MongoTemplate(client, uri.substring(uri.lastIndexOf('/') + 1).split("\\?")[0]);
    template.dropCollection(CafeTable.class);
    // The mock holds no table, so only the age of a claim keeps it.
    claim = new CafeTableClaim(mock(CafeTableOccupancy.class), template);
  }

  @AfterAll
  static void tearDown() {
    template.dropCollection(CafeTable.class);
    client.close();
  }

  @Test
  void twoThreadsOneWinner() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (int round = 0; round < 100; round++) {
        // Odd rounds start from a stale claim, even ones from a free table.
        String id = round % 2 == 0 ? saved(null, null) : saved("stale", Instant.now().minusSeconds(60));
        CyclicBarrier bothRead = new CyclicBarrier(2);
        Future<Boolean> a = pool.submit(() -> readThenClaim(id, "a", bothRead));
        Future<Boolean> b = pool.submit(() -> readThenClaim(id, "b", bothRead));

        boolean aWon = a.get(10, TimeUnit.SECONDS);
        boolean bWon = b.get(10, TimeUnit.SECONDS);

        assertNotEquals(aWon, bWon, "round " + round);
        assertEquals(aWon ? "a" : "b", read(id).getClaimGroupId());
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void aStaleClaimRenewedSinceItWasReadIsNotTaken() {
    String id = saved("g-1", Instant.now().minusSeconds(60));
    CafeTable readByOther = read(id);

    assertTrue(claim.tryClaim(read(id), "g-1", Instant.now()));

    assertFalse(claim.tryClaim(readByOther, "g-2", Instant.now()));
    assertEquals("g-1", read(id).getClaimGroupId());
  }

  @Test
  void twoRequestsOfOneGroupBothKeepTheTable() {
    String id = saved(null, null);
    CafeTable first = read(id);
    CafeTable second = read(id);

    assertTrue(claim.tryClaim(first, "g-1", Instant.now()));
    assertTrue(claim.tryClaim(second, "g-1", Instant.now()));
  }

  @Test
  void releaseLeavesAnotherGroupsClaim() {
    String id = saved("g-1", Instant.now());

    claim.release(id, "g-2");
    assertEquals("g-1", read(id).getClaimGroupId());

    claim.release(id, "g-1");
    assertNull(read(id).getClaimGroupId());
    assertNull(read(id).getClaimedAt());
    assertTrue(claim.tryClaim(read(id), "g-2", Instant.now()));
  }

  @Test
  void aFailedOpenerCannotRemoveASessionSomeoneJoined() {
    Instant claimedAt = Instant.now();
    String joined = saved(null, null);
    assertTrue(claim.tryClaim(read(joined), "g-1", claimedAt));
    assertTrue(claim.renew(joined, "g-1", claimedAt.plusMillis(5)));
    assertFalse(claim.releaseUnjoined(joined, "g-1", claimedAt));
    assertEquals("g-1", read(joined).getClaimGroupId());

    String alone = saved(null, null);
    assertTrue(claim.tryClaim(read(alone), "g-1", claimedAt));
    assertTrue(claim.releaseUnjoined(alone, "g-1", claimedAt));
    assertNull(read(alone).getClaimGroupId());
    assertFalse(claim.renew(alone, "g-1", Instant.now()));
  }

  private static boolean readThenClaim(String id, String groupId, CyclicBarrier bothRead)
      throws Exception {
    CafeTable table = read(id);
    bothRead.await(10, TimeUnit.SECONDS);
    return claim.tryClaim(table, groupId, Instant.now());
  }

  private static CafeTable read(String id) {
    return template.findById(id, CafeTable.class);
  }

  private static String saved(String claimGroupId, Instant claimedAt) {
    CafeTable table = new CafeTable();
    table.setShopId("shop-1");
    table.setClaimGroupId(claimGroupId);
    table.setClaimedAt(claimedAt);
    return template.save(table).getId();
  }
}
