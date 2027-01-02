package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.mongodb.client.result.UpdateResult;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** Moving a guest to another table (cafe-dine-in-ux H3), without a database. */
class CafeTableMoveTest {

  private static final String SHOP = "shop-1";

  private CafeTableGroupRepository groups;
  private CafeTableRepository tables;
  private CafeQrSettingsRepository settings;
  private PurchaseRepository purchases;
  private CafeTableOccupancy occupancy;
  private CafeTableClaim claim;
  private MongoTemplate template;
  private CafeTableMove move;
  private CafeTableGroup group;
  private CafeTable target;

  @BeforeEach
  void setUp() {
    groups = mock(CafeTableGroupRepository.class);
    tables = mock(CafeTableRepository.class);
    settings = mock(CafeQrSettingsRepository.class);
    purchases = mock(PurchaseRepository.class);
    occupancy = mock(CafeTableOccupancy.class);
    claim = mock(CafeTableClaim.class);
    template = mock(MongoTemplate.class);
    move = new CafeTableMove(groups, tables, settings, purchases, occupancy, claim, template);
    group = new CafeTableGroup();
    group.setId("g7");
    group.setShopId(SHOP);
    group.setTableId("t7");
    group.setStatus(CafeTableGroupStatus.OPEN);
    when(groups.findByIdAndShopId("g7", SHOP)).thenReturn(Optional.of(group));
    target = new CafeTable();
    target.setId("t11");
    target.setShopId(SHOP);
    target.setName("T11");
    when(tables.findByIdAndShopId("t11", SHOP)).thenReturn(Optional.of(target));
    when(template.updateFirst(any(Query.class), any(Update.class), eq(CafeTableGroup.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
  }

  private void oneCustomerPerTable() {
    CafeQrSettings s = new CafeQrSettings();
    s.setMultipleCustomersPerTable(false);
    when(settings.findById(SHOP)).thenReturn(Optional.of(s));
  }

  @Test
  void theSessionItsOrdersAndItsOpenBillTakeTheNewTableAndTheOldClaimIsReleased() {
    group.setPurchaseId("b1");
    Purchase bill = new Purchase();
    bill.setId("b1");
    bill.setStatus(PurchaseStatus.CREATED);
    when(purchases.findById("b1")).thenReturn(Optional.of(bill));

    move.move(SHOP, "g7", "t11");

    ArgumentCaptor<Update> orderUpdate = ArgumentCaptor.forClass(Update.class);
    verify(template).updateMulti(any(Query.class), orderUpdate.capture(), eq(CafeTableOrder.class));
    assertEquals("T11", orderUpdate.getValue().getUpdateObject().get("$set", org.bson.Document.class).get("tableName"));
    ArgumentCaptor<Update> billUpdate = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(any(Query.class), billUpdate.capture(), eq(Purchase.class));
    assertEquals("T11", billUpdate.getValue().getUpdateObject().get("$set", org.bson.Document.class).get("tableLabel"));
    verify(claim).release("t7", "g7");
  }

  @Test
  void aRetryAfterTheMoveWentThroughChangesNothing() {
    group.setTableId("t11");

    move.move(SHOP, "g7", "t11");

    verify(template, never()).updateFirst(any(Query.class), any(Update.class), any(Class.class));
    verify(template, never()).updateMulti(any(Query.class), any(Update.class), any(Class.class));
  }

  @Test
  void withOneCustomerPerTableATakenTableIsRefused() {
    oneCustomerPerTable();
    when(occupancy.holding(SHOP, "t11")).thenReturn(List.of(new CafeTableOccupancy.Session(new CafeTableGroup(), null, List.of())));

    BaseException e = assertThrows(BaseException.class, () -> move.move(SHOP, "g7", "t11"));

    assertEquals(ErrorCode.CAFE_TABLE_TAKEN, e.getErrorCode());
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), any(Class.class));
  }

  @Test
  void withOneCustomerPerTableTheGuestTakesTheFreeTablesClaim() {
    oneCustomerPerTable();
    when(occupancy.holding(SHOP, "t11")).thenReturn(List.of());
    when(claim.tryClaim(eq(target), eq("g7"), any())).thenReturn(true);

    move.move(SHOP, "g7", "t11");

    verify(claim).tryClaim(eq(target), eq("g7"), any());
    verify(claim).release("t7", "g7");
  }

  @Test
  void aSessionChangedMeanwhileGivesTheNewClaimBack() {
    oneCustomerPerTable();
    when(occupancy.holding(SHOP, "t11")).thenReturn(List.of());
    when(claim.tryClaim(eq(target), eq("g7"), any())).thenReturn(true);
    when(template.updateFirst(any(Query.class), any(Update.class), eq(CafeTableGroup.class)))
        .thenReturn(UpdateResult.acknowledged(0, 0L, null));

    assertThrows(ValidationException.class, () -> move.move(SHOP, "g7", "t11"));

    verify(claim).release("t11", "g7");
    verify(claim, never()).release("t7", "g7");
  }

  @Test
  void anEndedSessionADisabledTableAndAnotherShopsTableDoNotMove() {
    target.setActive(false);
    assertThrows(ValidationException.class, () -> move.move(SHOP, "g7", "t11"));

    assertThrows(ResourceNotFoundException.class, () -> move.move(SHOP, "g7", "elsewhere"));

    group.setStatus(CafeTableGroupStatus.CLOSED);
    target.setActive(true);
    assertThrows(ValidationException.class, () -> move.move(SHOP, "g7", "t11"));
    assertThrows(ValidationException.class, () -> move.move(SHOP, "g7", " "));
    verify(template, never()).updateMulti(any(Query.class), any(Update.class), any(Class.class));
  }

  @Test
  void aGuestCannotBeMovedOntoTheShopQr() {
    target.setShopQr(true);

    assertThrows(ValidationException.class, () -> move.move(SHOP, "g7", "t11"));
    verify(template, never()).updateMulti(any(Query.class), any(Update.class), any(Class.class));
  }
}
