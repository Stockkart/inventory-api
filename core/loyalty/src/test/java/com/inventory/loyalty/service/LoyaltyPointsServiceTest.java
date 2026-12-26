package com.inventory.loyalty.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.EntitlementException;
import com.inventory.loyalty.domain.model.LoyaltyPointsEntry;
import com.inventory.loyalty.domain.model.LoyaltySettings;
import com.inventory.loyalty.domain.repository.LoyaltyPointsRepository;
import com.inventory.loyalty.domain.repository.LoyaltySettingsRepository;
import com.inventory.plan.api.Entitlements;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LoyaltyPointsServiceTest {

  /** 26 December 2026, 11:30 in India. */
  private static final Instant NOW = Instant.parse("2026-12-26T06:00:00Z");
  private static final Instant DAY_START = Instant.parse("2026-12-25T18:30:00Z");

  @Mock private LoyaltySettingsRepository settings;
  @Mock private LoyaltyPointsRepository points;
  @Mock private Entitlements entitlements;
  @InjectMocks private LoyaltyPointsService service;

  private final LoyaltySettings rules = new LoyaltySettings();

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    rules.setEnabled(true);
    rules.setEarnPoints(1);
    rules.setEarnPerAmount(new BigDecimal("100"));
    lenient().when(settings.findById("shop-1")).thenReturn(Optional.of(rules));
  }

  private static BigDecimal rupees(String value) {
    return new BigDecimal(value);
  }

  private LoyaltyPointsEntry saved() {
    ArgumentCaptor<LoyaltyPointsEntry> entry = ArgumentCaptor.forClass(LoyaltyPointsEntry.class);
    verify(points).insert(entry.capture());
    return entry.getValue();
  }

  private static LoyaltyPointsEntry entry(String purchaseId, int pts, String amount, Instant expiresAt) {
    LoyaltyPointsEntry e = new LoyaltyPointsEntry();
    e.setMemberId("m-1");
    e.setPurchaseId(purchaseId);
    e.setPoints(pts);
    e.setAmount(new BigDecimal(amount));
    e.setExpiresAt(expiresAt);
    return e;
  }

  @Test
  void pointsAreWholeAndRoundedDownAndNeverExpireWithoutASetting() {
    assertEquals(9, service.earn("shop-1", "m-1", "p-1", rupees("999.99"), "staff-1"));

    assertEquals("EARN|p-1", saved().getId());
    assertEquals(9, saved().getPoints());
    assertNull(saved().getExpiresAt());
  }

  @Test
  void theyExpireAtTheEndOfTheDayInIndia() {
    rules.setPointsExpiryDays(30);

    service.earn("shop-1", "m-1", "p-1", rupees("500"), "staff-1");

    assertEquals(Instant.parse("2027-01-25T18:30:00Z"), saved().getExpiresAt());
  }

  @Test
  void nothingIsEarnedBelowTheMinimumBillOrWithLoyaltyOffOrNoRule() {
    rules.setEarnMinimumBill(rupees("200"));
    assertEquals(0, service.earn("shop-1", "m-1", "p-1", rupees("199"), "staff-1"));
    rules.setEarnMinimumBill(null);
    rules.setEnabled(false);
    assertEquals(0, service.earn("shop-1", "m-1", "p-1", rupees("500"), "staff-1"));
    rules.setEnabled(true);
    rules.setEarnPoints(null);
    assertEquals(0, service.earn("shop-1", "m-1", "p-1", rupees("500"), "staff-1"));
    verify(points, never()).insert(any(LoyaltyPointsEntry.class));
  }

  @Test
  void aShopWhoseModuleEndedEarnsNothing() {
    org.mockito.Mockito.doThrow(org.mockito.Mockito.mock(EntitlementException.class))
        .when(entitlements).requireFeature("shop-1", PlanFeature.CRM_LOYALTY);

    assertEquals(0, service.earn("shop-1", "m-1", "p-1", rupees("500"), "staff-1"));
  }

  @Test
  void theFourthBillOfTheDayEarnsNothing() {
    when(points.countByShopIdAndMemberIdAndTypeAndCreatedAtGreaterThanEqual(
        eq("shop-1"), eq("m-1"), eq(LoyaltyPointsEntry.Type.EARN), eq(DAY_START))).thenReturn(3L);

    assertEquals(0, service.earn("shop-1", "m-1", "p-4", rupees("500"), "staff-1"));
  }

  @Test
  void completingTheSameBillAgainCountsOnce() {
    when(points.findById("EARN|p-1")).thenReturn(Optional.of(entry("p-1", 5, "500", null)));

    assertEquals(5, service.earn("shop-1", "m-1", "p-1", rupees("500"), "staff-1"));
    verify(points, never()).insert(any(LoyaltyPointsEntry.class));
  }

  @Test
  void theBalanceIsWhatIsStillUnexpiredAndZeroWithoutRows() {
    when(points.unexpiredPoints("shop-1", "m-1", NOW)).thenReturn(8, (Integer) null);

    assertEquals(8, service.balance("shop-1", "m-1"));
    assertEquals(0, service.balance("shop-1", "m-1"));
  }

  @Test
  void partReturnsAddUpToExactlyTheFullReturn() {
    LoyaltyPointsEntry earned = entry("p-1", 10, "1000", null);
    when(points.findById("EARN|p-1")).thenReturn(Optional.of(earned));
    when(points.findByShopIdAndPurchaseId("shop-1", "p-1")).thenReturn(List.of(earned));

    service.takeBack("shop-1", "p-1", "r-1", rupees("333"), false, "staff-2");

    assertEquals("BACK|r-1", saved().getId());
    assertEquals(-4, saved().getPoints());
    assertEquals("staff-2", saved().getCreatedBy());

    org.mockito.Mockito.clearInvocations(points);
    LoyaltyPointsEntry first = entry("p-1", -4, "333", null);
    first.setType(LoyaltyPointsEntry.Type.BACK);
    when(points.findByShopIdAndPurchaseId("shop-1", "p-1")).thenReturn(List.of(earned, first));

    service.takeBack("shop-1", "p-1", "r-2", rupees("666"), true, "staff-2");

    assertEquals(-6, saved().getPoints());
  }

  @Test
  void returningAllButAPieceLeavesNoFreePoint() {
    LoyaltyPointsEntry earned = entry("p-1", 1, "199", null);
    when(points.findById("EARN|p-1")).thenReturn(Optional.of(earned));
    when(points.findByShopIdAndPurchaseId("shop-1", "p-1")).thenReturn(List.of(earned));

    service.takeBack("shop-1", "p-1", "r-1", rupees("198"), false, "staff-2");

    assertEquals(-1, saved().getPoints());
  }

  @Test
  void whatIsLeftBelowTheMinimumBillKeepsNothing() {
    LoyaltyPointsEntry earned = entry("p-1", 5, "500", null);
    earned.setMinimumBill(rupees("500"));
    when(points.findById("EARN|p-1")).thenReturn(Optional.of(earned));
    when(points.findByShopIdAndPurchaseId("shop-1", "p-1")).thenReturn(List.of(earned));

    service.takeBack("shop-1", "p-1", "r-1", rupees("100"), false, "staff-2");

    assertEquals(-5, saved().getPoints());
  }

  @Test
  void theEarningRowKeepsTheStaffUserAndTheMinimumThatApplied() {
    rules.setEarnMinimumBill(rupees("200"));

    service.earn("shop-1", "m-1", "p-1", rupees("500"), "staff-1");

    assertEquals("staff-1", saved().getCreatedBy());
    assertEquals(rupees("200"), saved().getMinimumBill());
  }

  @Test
  void aReturnOfABillThatEarnedNothingChangesNothing() {
    service.takeBack("shop-1", "p-9", "r-1", rupees("100"), true, "staff-2");

    verify(points, never()).insert(any(LoyaltyPointsEntry.class));
  }
}
