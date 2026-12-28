package com.inventory.shopvoucher.service;

import org.springframework.data.mongodb.core.query.Query;
import org.springframework.dao.DuplicateKeyException;
import org.mockito.InOrder;
import java.util.stream.Stream;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CountDownLatch;
import com.inventory.shopvoucher.domain.model.VoucherCustomerUses;
import com.inventory.shopvoucher.api.port.VoucherShopPort;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.entitlement.PlanFeature;
import com.mongodb.client.result.UpdateResult;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.EntitlementException;
import com.inventory.common.exception.ValidationException;
import com.inventory.shopvoucher.domain.model.ShopVoucher;
import com.inventory.shopvoucher.domain.model.VoucherUse;
import com.inventory.shopvoucher.domain.repository.ShopVoucherRepository;
import com.inventory.shopvoucher.domain.repository.VoucherUseRepository;
import com.inventory.shopvoucher.rest.dto.request.CreateVoucherRequest;
import com.inventory.plan.api.Entitlements;
import com.inventory.user.api.ShopPermissions;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;

@ExtendWith(MockitoExtension.class)
class ShopVoucherServiceTest {

  /** 28 December 2026, 11:30 in India. */
  private static final Instant NOW = Instant.parse("2026-12-28T06:00:00Z");

  @Mock private ShopVoucherRepository vouchers;
  @Mock private VoucherUseRepository uses;
  @Mock private Entitlements entitlements;
  @Mock private ShopPermissions permissions;
  @Mock private MongoTemplate mongo;
  @Mock private VoucherShopPort shops;
  @InjectMocks private ShopVoucherService service;

  private final ShopVoucher saved = new ShopVoucher();

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    saved.setId("shop-1:SAVE10");
    saved.setShopId("shop-1");
    saved.setCode("SAVE10");
    saved.setPercent(true);
    saved.setValue(new BigDecimal("10"));
    saved.setActive(true);
    saved.setShowToCustomers(true);
    lenient().when(vouchers.findById("shop-1:SAVE10")).thenReturn(Optional.of(saved));
    lenient().when(vouchers.findByShopId("shop-1")).thenReturn(List.of(saved));
    lenient().when(permissions.hasOwnerAccess("shop-1", "owner")).thenReturn(true);
    lenient().when(shops.sellsByQr("shop-1")).thenReturn(true);
  }

  private static CreateVoucherRequest request() {
    CreateVoucherRequest r = new CreateVoucherRequest();
    r.setCode(" diwali-50 ");
    r.setPercent(false);
    r.setValue(new BigDecimal("50"));
    return r;
  }

  @Test
  void theOwnerMakesAVoucherAndItsCodeIsKeptInCapitals() {
    service.create("shop-1", "owner", request());

    ArgumentCaptor<ShopVoucher> made = ArgumentCaptor.forClass(ShopVoucher.class);
    verify(vouchers).insert(made.capture());
    assertEquals("shop-1:DIWALI-50", made.getValue().getId());
    assertEquals("DIWALI-50", made.getValue().getCode());
    assertTrue(made.getValue().isActive());
  }

  @Test
  void staffCannotMakeAVoucher() {
    assertThrows(BaseException.class, () -> service.create("shop-1", "cashier", request()));
    verify(vouchers, never()).insert(any(ShopVoucher.class));
  }

  @Test
  void aPercentageAboveAHundredIsRefused() {
    CreateVoucherRequest r = request();
    r.setPercent(true);
    r.setValue(new BigDecimal("101"));

    assertThrows(ValidationException.class, () -> service.create("shop-1", "owner", r));
  }

  @Test
  void aCodeIsFoundHoweverItIsTyped() {
    assertEquals("SAVE10", service.terms("shop-1", " save10 ", null).code());
  }

  @Test
  void refusedWhenOffNotStartedEndedOrUsedUp() {
    saved.setActive(false);
    assertThrows(ValidationException.class, () -> service.terms("shop-1", "SAVE10", null));

    saved.setActive(true);
    saved.setStartsOn(LocalDate.of(2026, 12, 29));
    assertThrows(ValidationException.class, () -> service.terms("shop-1", "SAVE10", null));

    saved.setStartsOn(null);
    saved.setEndsOn(LocalDate.of(2026, 12, 27));
    assertThrows(ValidationException.class, () -> service.terms("shop-1", "SAVE10", null));

    saved.setEndsOn(LocalDate.of(2026, 12, 28));
    saved.setUsesLeft(0);
    assertThrows(ValidationException.class, () -> service.terms("shop-1", "SAVE10", null));

    saved.setUsesLeft(1);
    assertEquals("SAVE10", service.terms("shop-1", "SAVE10", null).code());
  }

  @Test
  void aPerCustomerLimitNeedsAPhoneAndIsHeld() {
    saved.setUsesPerCustomer(1);
    assertThrows(ValidationException.class, () -> service.terms("shop-1", "SAVE10", null));

    when(mongo.findById("shop-1:SAVE10:9876543210", VoucherCustomerUses.class))
        .thenReturn(new VoucherCustomerUses("shop-1:SAVE10:9876543210", 1));
    assertThrows(ValidationException.class, () -> service.terms("shop-1", "SAVE10", "9876543210"));
  }

  @Test
  void aShopWithoutTheModuleHasNoVouchers() {
    doThrow(new EntitlementException(ErrorCode.ACCESS_DENIED, "no", Map.of()))
        .when(entitlements).requireFeature("shop-1", PlanFeature.CRM_LOYALTY);

    assertThrows(ValidationException.class, () -> service.terms("shop-1", "SAVE10", null));
    assertTrue(service.offers("shop-1").isEmpty());
  }

  @Test
  void redeemingABillTwiceCountsOnce() {
    when(uses.findById("bill-1")).thenReturn(Optional.of(
        new VoucherUse("bill-1", "shop-1", "shop-1:SAVE10", null, NOW)));

    service.redeem("shop-1", "SAVE10", "bill-1", null);

    verify(uses, never()).insert(any(VoucherUse.class));
  }

  @Test
  void aUsedVoucherCannotBeDeleted() {
    saved.setUsedCount(1);

    assertThrows(ValidationException.class, () -> service.delete("shop-1", "owner", "SAVE10"));
    verify(vouchers, never()).deleteById(eq("shop-1:SAVE10"));
  }

  @Test
  void completingAfterTheModuleEndedSaysToRemoveTheVoucher() {
    doThrow(new EntitlementException(ErrorCode.ACCESS_DENIED, "no", Map.of()))
        .when(entitlements).requireFeature("shop-1", PlanFeature.CRM_LOYALTY);

    assertThrows(ValidationException.class, () -> service.redeem("shop-1", "SAVE10", "bill-1", null));
  }

  @Test
  void theListSaysWhetherThePlanHasVouchers() {
    assertTrue(service.list("shop-1", "owner").isAvailable());
    assertEquals("SAVE10", service.list("shop-1", "owner").getVouchers().get(0).getCode());

    doThrow(new EntitlementException(ErrorCode.ACCESS_DENIED, "no", Map.of()))
        .when(entitlements).requireFeature("shop-1", PlanFeature.CRM_LOYALTY);
    assertTrue(service.list("shop-1", "owner").getVouchers().isEmpty());
  }

  @Test
  void aRejectedOrderDeletesItsRecordFirstThenRaisesTheCounters() {
    when(mongo.findAndRemove(any(Query.class), eq(VoucherUse.class))).thenReturn(
        new VoucherUse("order-1", "shop-1", "shop-1:SAVE10", "9876543210", NOW));

    service.release("order-1");

    InOrder order = inOrder(mongo);
    order.verify(mongo).findAndRemove(any(Query.class), eq(VoucherUse.class));
    order.verify(mongo, atLeastOnce()).updateFirst(any(Query.class), any(), eq(ShopVoucher.class));
  }

  @Test
  void aUseAlreadyReleasedRaisesNothing() {
    service.release("order-1");

    verify(mongo, never()).updateFirst(any(Query.class), any(), eq(ShopVoucher.class));
    verify(mongo, never()).updateFirst(any(Query.class), any(), eq(VoucherCustomerUses.class));
  }

  @Test
  void twoOrdersAtOnceCannotBothPassTheCustomerLimit() throws Exception {
    saved.setUsesPerCustomer(1);
    AtomicBoolean taken = new AtomicBoolean();
    // the database's single step: whoever writes the counter first wins
    when(mongo.upsert(any(Query.class), any(), eq(VoucherCustomerUses.class))).thenAnswer(i -> {
      if (!taken.compareAndSet(false, true)) {
        throw new DuplicateKeyException("counter");
      }
      return UpdateResult.acknowledged(0, 0L, null);
    });
    lenient().when(mongo.updateFirst(any(Query.class), any(), eq(VoucherCustomerUses.class)))
        .thenReturn(UpdateResult.acknowledged(0, 0L, null));
    when(mongo.updateFirst(any(Query.class), any(), eq(ShopVoucher.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
    CountDownLatch go = new CountDownLatch(1);
    AtomicInteger counted = new AtomicInteger();
    AtomicInteger refused = new AtomicInteger();
    List<Thread> orders = Stream.of("order-1", "order-2").map(id -> new Thread(() -> {
      try {
        go.await();
        service.redeem("shop-1", "SAVE10", id, "9876543210");
        counted.incrementAndGet();
      } catch (ValidationException e) {
        refused.incrementAndGet();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    })).toList();
    orders.forEach(Thread::start);
    go.countDown();
    for (Thread order : orders) {
      order.join();
    }

    assertEquals(1, counted.get());
    assertEquals(1, refused.get());
    verify(uses).insert(any(VoucherUse.class));
  }

  @Test
  void onlyTheOwnerOfAQrCafeManagesVouchers() {
    assertTrue(service.list("shop-1", "owner").isManageable());
    assertFalse(service.list("shop-1", "cashier").isManageable());
  }

  @Test
  void aVoucherIsRefusedAtAShopWithoutQrOrdering() {
    when(shops.sellsByQr("shop-1")).thenReturn(false);

    assertThrows(ValidationException.class, () -> service.create("shop-1", "owner", request()));
    verify(vouchers, never()).insert(any(ShopVoucher.class));
    assertFalse(service.list("shop-1", "owner").isManageable());
  }
}
