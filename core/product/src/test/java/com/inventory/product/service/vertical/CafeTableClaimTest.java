package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.service.vertical.CafeTableOccupancy.Session;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** What is decided and sent; {@link CafeTableClaimIT} proves the write itself against MongoDB. */
class CafeTableClaimTest {

  private static final Instant NOW = Instant.parse("2026-12-29T14:00:00Z");

  private CafeTableOccupancy occupancy;
  private MongoTemplate template;
  private CafeTableClaim claim;

  @BeforeEach
  void setUp() {
    occupancy = mock(CafeTableOccupancy.class);
    template = mock(MongoTemplate.class);
    claim = new CafeTableClaim(occupancy, template);
    claim.rereadPause = Duration.ZERO;
  }

  @Test
  void claimsAFreeTable() {
    writeMatches(true);

    assertTrue(claim.tryClaim(table(null, null), "g-new", NOW));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).findAndModify(query.capture(), update.capture(), eq(CafeTable.class));
    assertEquals(claimableBy("g-new", null, null), query.getValue().getQueryObject());
    assertEquals(
        new Document("claimGroupId", "g-new").append("claimedAt", NOW),
        update.getValue().getUpdateObject().get("$set"));
  }

  @Test
  void refusesAClaimYoungerThanThirtySeconds() {
    assertFalse(claim.tryClaim(table("g-old", NOW.minusMillis(29_999)), "g-new", NOW));

    verifyNoInteractions(template);
  }

  @Test
  void takesOverAStaleClaim() {
    Instant claimedAt = NOW.minus(CafeTableClaim.CLAIM_GRACE);
    when(occupancy.holding("shop-1", "t-1")).thenReturn(List.of(session("g-other")));
    writeMatches(true);

    assertTrue(claim.tryClaim(table("g-old", claimedAt), "g-new", NOW));

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    verify(template).findAndModify(query.capture(), any(Update.class), eq(CafeTable.class));
    assertEquals(claimableBy("g-new", "g-old", claimedAt), query.getValue().getQueryObject());
  }

  @Test
  void keepsAnOldClaimWhoseSessionStillHolds() {
    when(occupancy.holding("shop-1", "t-1")).thenReturn(List.of(session("g-old")));

    assertFalse(claim.tryClaim(table("g-old", NOW.minusSeconds(3600)), "g-new", NOW));

    verifyNoInteractions(template);
  }

  @Test
  void aGroupCanClaimItsOwnTableAgain() {
    writeMatches(true);

    assertTrue(claim.tryClaim(table("g-1", NOW.minusSeconds(5)), "g-1", NOW));
  }

  @Test
  void losesWhenTheClaimChangedUnderneath() {
    writeMatches(false);

    assertFalse(claim.tryClaim(table(null, null), "g-new", NOW));
  }

  @Test
  void releaseOnlyRemovesItsOwn() {
    claim.release("t-1", "g-1");

    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(query.capture(), update.capture(), eq(CafeTable.class));
    assertEquals(
        new Document("_id", "t-1").append("claimGroupId", "g-1"), query.getValue().getQueryObject());
    assertEquals(
        new Document("claimGroupId", 1).append("claimedAt", 1),
        update.getValue().getUpdateObject().get("$unset"));
  }

  @Test
  void waitsForASessionStillBeingSaved() {
    CafeTableGroup saved = new CafeTableGroup();
    when(template.findById("t-1", CafeTable.class)).thenReturn(table("g-1", NOW));
    when(template.findById("g-1", CafeTableGroup.class)).thenReturn(null, null, saved);

    assertSame(saved, claim.awaitSession("t-1"));
  }

  @Test
  void givesUpAfterFiveRereads() {
    when(template.findById("t-1", CafeTable.class)).thenReturn(table("g-1", NOW));

    BaseException e = assertThrows(BaseException.class, () -> claim.awaitSession("t-1"));

    assertEquals(ErrorCode.CAFE_ORDER_CHANGED, e.getErrorCode());
    assertEquals("This table is being opened. Try again.", e.getMessage());
    verify(template, times(6)).findById("g-1", CafeTableGroup.class);
  }

  @Test
  void aClaimGivenUpMeanwhileAsksToTryAgainAtOnce() {
    when(template.findById("t-1", CafeTable.class)).thenReturn(table(null, null));

    assertThrows(BaseException.class, () -> claim.awaitSession("t-1"));

    verify(template, times(1)).findById("t-1", CafeTable.class);
  }

  private void writeMatches(boolean matches) {
    when(template.findAndModify(any(Query.class), any(Update.class), eq(CafeTable.class)))
        .thenReturn(matches ? new CafeTable() : null);
  }

  private static Document claimableBy(String groupId, String readGroupId, Instant readClaimedAt) {
    return new Document("_id", "t-1")
        .append(
            "$or",
            List.of(
                new Document("claimGroupId", groupId),
                new Document("claimGroupId", readGroupId).append("claimedAt", readClaimedAt)));
  }

  private static CafeTable table(String claimGroupId, Instant claimedAt) {
    CafeTable table = new CafeTable();
    table.setId("t-1");
    table.setShopId("shop-1");
    table.setClaimGroupId(claimGroupId);
    table.setClaimedAt(claimedAt);
    return table;
  }

  private static Session session(String groupId) {
    CafeTableGroup group = new CafeTableGroup();
    group.setId(groupId);
    return new Session(group, null, List.of());
  }
}
