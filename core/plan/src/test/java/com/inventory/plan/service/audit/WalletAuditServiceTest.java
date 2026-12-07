package com.inventory.plan.service.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ReferralShop;
import com.inventory.plan.domain.model.ReferralReward;
import com.inventory.plan.domain.model.ReferralRewardStatus;
import com.inventory.plan.domain.model.ShopCreditEntry;
import com.inventory.plan.domain.model.ShopCreditSource;
import com.inventory.plan.domain.repository.ReferralRewardRepository;
import com.inventory.plan.domain.repository.ShopCreditEntryRepository;
import com.inventory.plan.rest.dto.response.AuditWalletPageResponse;
import com.inventory.plan.rest.dto.response.AuditWalletRow;
import com.inventory.plan.rest.dto.response.PlanMisResponse;
import com.inventory.plan.service.mis.PlanMisService;
import com.inventory.plan.service.mis.WalletTotals;
import com.inventory.plan.validation.AuditQueryValidator;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WalletAuditServiceTest {

  /** 2026-12-07 15:30 IST. */
  private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
  private static final LocalDate FROM = LocalDate.parse("2026-11-01");
  private static final LocalDate TO = LocalDate.parse("2026-11-30");
  /** 1 Nov 00:00 IST and 1 Dec 00:00 IST. */
  private static final Instant START = Instant.parse("2026-10-31T18:30:00Z");
  private static final Instant END = Instant.parse("2026-11-30T18:30:00Z");
  private static final WalletTotals BALANCES = new WalletTotals(new BigDecimal("700"), new BigDecimal("40"));

  @Mock private ShopCreditEntryRepository entryRepository;
  @Mock private ReferralRewardRepository rewardRepository;
  @Mock private ShopPort shopPort;
  @Mock private PlanMisService planMisService;

  @Spy private AuditQueryValidator validator = new AuditQueryValidator();

  @InjectMocks private WalletAuditService service;

  private final List<ShopCreditEntry> entries = new ArrayList<>();
  private final List<ReferralReward> rewards = new ArrayList<>();

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    when(planMisService.walletBalances()).thenReturn(BALANCES);
    when(entryRepository.findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(any(), any())).thenAnswer(i -> {
      Instant from = i.getArgument(0);
      Instant to = i.getArgument(1);
      return entries.stream().filter(e -> !e.getCreatedAt().isBefore(from) && e.getCreatedAt().isBefore(to)).toList();
    });
    when(entryRepository.findByShopIdOrderByCreatedAtDesc(anyString())).thenAnswer(i ->
        entries.stream().filter(e -> i.getArgument(0).equals(e.getShopId())).toList());
    when(rewardRepository.findAllById(anyCollection())).thenAnswer(i -> {
      Collection<String> ids = i.getArgument(0);
      return rewards.stream().filter(r -> ids.contains(r.getId())).toList();
    });
    when(shopPort.referralShops(anyCollection())).thenAnswer(i -> {
      Collection<String> ids = i.getArgument(0);
      return ids.stream().map(id -> new ReferralShop(id, "Shop " + id, null, null, null)).toList();
    });
  }

  private ShopCreditEntry entry(String id, String shopId, ShopCreditSource source, String sourceId, String amount,
      String createdAt) {
    ShopCreditEntry e = ShopCreditEntry.builder().id(id).shopId(shopId).referenceId("ref-" + id).source(source)
        .sourceId(sourceId).amount(new BigDecimal(amount)).availableDelta(new BigDecimal(amount))
        .reservedDelta(BigDecimal.ZERO).outstandingDelta(BigDecimal.ZERO).availableAfter(new BigDecimal(amount))
        .reservedAfter(BigDecimal.ZERO).outstandingAfter(BigDecimal.ZERO).createdByUserId("u1")
        .createdAt(Instant.parse(createdAt)).build();
    entries.add(e);
    return e;
  }

  private AuditWalletPageResponse list(String shopId, String source, String q, LocalDate from, LocalDate to) {
    return service.list(from, to, shopId, source, q, null, null);
  }

  @Test
  void totalsEqualMisWalletForTheSameRange() {
    entry("e1", "s1", ShopCreditSource.REFERRAL_REWARD, "r1", "100", "2026-11-05T05:00:00Z");
    entry("e2", "s1", ShopCreditSource.ORDER_REDEMPTION, "o1", "30", "2026-11-06T05:00:00Z");
    entry("e3", "s2", ShopCreditSource.ORDER_REFUND, "o2", "20", "2026-11-07T05:00:00Z");
    entry("e4", "s2", ShopCreditSource.CLAWBACK, "r2", "10", "2026-11-08T05:00:00Z");
    entry("e5", "s2", ShopCreditSource.MANUAL_ADJUSTMENT, "a1", "15", "2026-11-09T05:00:00Z");
    entry("e6", "s2", ShopCreditSource.REFERRAL_REWARD, "r3", "999", "2026-12-01T05:00:00Z");
    entry("e7", "s2", ShopCreditSource.REFERRAL_REWARD, "r4", "888", "2026-10-31T18:29:59Z");

    PlanMisResponse.Wallet totals = list(null, null, null, FROM, TO).getTotals();

    List<ShopCreditEntry> mis = entries.stream()
        .filter(e -> !e.getCreatedAt().isBefore(START) && e.getCreatedAt().isBefore(END)).toList();
    assertThat(totals).isEqualTo(PlanMisService.wallet(mis, BALANCES));
    assertThat(totals.getRewardsCredited()).isEqualByComparingTo("100");
    assertThat(totals.getOutstandingLiability()).isEqualByComparingTo("700");
  }

  @Test
  void totalsCoverTheWholeFilteredSetNotJustThePage() {
    for (int i = 0; i < 3; i++) {
      entry("e" + i, "s1", ShopCreditSource.REFERRAL_REWARD, "r" + i, "10", "2026-11-0" + (i + 1) + "T05:00:00Z");
    }
    AuditWalletPageResponse page = service.list(FROM, TO, null, null, null, 0, 2);

    assertThat(page.getEntries()).hasSize(2);
    assertThat(page.getTotalItems()).isEqualTo(3);
    assertThat(page.getTotalPages()).isEqualTo(2);
    assertThat(page.getTotals().getRewardsCredited()).isEqualByComparingTo("30");
  }

  @Test
  void reservationRowsListedButNotSummed() {
    entry("e1", "s1", ShopCreditSource.ORDER_RESERVATION, "o1", "50", "2026-11-05T05:00:00Z");
    entry("e2", "s1", ShopCreditSource.RESERVATION_RELEASE, "o1", "50", "2026-11-06T05:00:00Z");
    entry("e3", "s1", ShopCreditSource.ORDER_REDEMPTION, "o2", "30", "2026-11-07T05:00:00Z");

    AuditWalletPageResponse page = list(null, null, null, FROM, TO);

    assertThat(page.getEntries()).hasSize(3);
    assertThat(page.getTotals().getSpentOnOrders()).isEqualByComparingTo("30");
    assertThat(page.getEntries()).extracting(AuditWalletRow::getLinkedOrderId).containsExactly("o2", "o1", "o1");
  }

  @Test
  void linkedOrderIdOnlyForOrderSources() {
    entry("e1", "s1", ShopCreditSource.ORDER_REFUND, "o9", "5", "2026-11-05T05:00:00Z");
    entry("e2", "s1", ShopCreditSource.MANUAL_ADJUSTMENT, "a1", "5", "2026-11-04T05:00:00Z");

    List<AuditWalletRow> rows = list(null, null, null, FROM, TO).getEntries();

    assertThat(rows.get(0).getLinkedOrderId()).isEqualTo("o9");
    assertThat(rows.get(1).getLinkedOrderId()).isNull();
    assertThat(rows.get(1).getReferral()).isNull();
  }

  @Test
  void referralRowCarriesRefereeShopName() {
    rewards.add(ReferralReward.builder().id("r1").referrerShopId("s1").refereeShopId("s7")
        .status(ReferralRewardStatus.CREDITED).build());
    entry("e1", "s1", ShopCreditSource.REFERRAL_REWARD, "r1", "100", "2026-11-05T05:00:00Z");
    entry("e2", "s1", ShopCreditSource.CLAWBACK, "r1", "100", "2026-11-06T05:00:00Z");

    List<AuditWalletRow> rows = list(null, null, null, FROM, TO).getEntries();

    assertThat(rows).allSatisfy(r -> {
      assertThat(r.getReferral().getRefereeShopName()).isEqualTo("Shop s7");
      assertThat(r.getReferral().getStatus()).isEqualTo("CREDITED");
      assertThat(r.getShopName()).isEqualTo("Shop s1");
    });
    verify(rewardRepository).findAllById(anyCollection());
    verify(shopPort).referralShops(anyCollection());
  }

  @Test
  void missingRewardLeavesReferralNull() {
    entry("e1", "s1", ShopCreditSource.REFERRAL_REWARD, "gone", "100", "2026-11-05T05:00:00Z");

    assertThat(list(null, null, null, FROM, TO).getEntries().get(0).getReferral()).isNull();
  }

  @Test
  void filterBySource() {
    entry("e1", "s1", ShopCreditSource.REFERRAL_REWARD, "r1", "100", "2026-11-05T05:00:00Z");
    entry("e2", "s1", ShopCreditSource.ORDER_REDEMPTION, "o1", "30", "2026-11-06T05:00:00Z");

    AuditWalletPageResponse page = list(null, "order_redemption", null, FROM, TO);

    assertThat(page.getEntries()).extracting(AuditWalletRow::getEntryId).containsExactly("e2");
    assertThat(page.getTotals().getRewardsCredited()).isEqualByComparingTo("0");
    assertThatThrownBy(() -> list(null, "nope", null, FROM, TO)).isInstanceOf(ValidationException.class);
  }

  @Test
  void queryMatchesReferenceOrSourceIdIgnoringCase() {
    entry("e1", "s1", ShopCreditSource.REFERRAL_REWARD, "AbC123", "100", "2026-11-05T05:00:00Z");
    entry("e2", "s1", ShopCreditSource.ORDER_REDEMPTION, "o1", "30", "2026-11-06T05:00:00Z");

    assertThat(list(null, null, "abc1", FROM, TO).getEntries()).extracting(AuditWalletRow::getEntryId)
        .containsExactly("e1");
    assertThat(list(null, null, "REF-E2", FROM, TO).getEntries()).extracting(AuditWalletRow::getEntryId)
        .containsExactly("e2");
  }

  @Test
  void shopWithoutDatesReadsWholeShopHistory() {
    entry("e1", "s1", ShopCreditSource.REFERRAL_REWARD, "r1", "100", "2025-01-05T05:00:00Z");
    entry("e2", "s2", ShopCreditSource.REFERRAL_REWARD, "r2", "100", "2025-01-05T05:00:00Z");

    AuditWalletPageResponse page = list("s1", null, null, null, null);

    assertThat(page.getEntries()).extracting(AuditWalletRow::getEntryId).containsExactly("e1");
    verify(entryRepository, never()).findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(any(), any());
    verify(entryRepository, never()).findAll();
  }

  @Test
  void shopWithDatesFiltersTheRangeAndShop() {
    entry("e1", "s1", ShopCreditSource.REFERRAL_REWARD, "r1", "100", "2026-11-05T05:00:00Z");
    entry("e2", "s2", ShopCreditSource.REFERRAL_REWARD, "r2", "100", "2026-11-05T05:00:00Z");

    assertThat(list("s1", null, null, FROM, TO).getEntries()).extracting(AuditWalletRow::getEntryId)
        .containsExactly("e1");
  }

  @Test
  void sortsNewestFirstThenById() {
    entry("b", "s1", ShopCreditSource.MANUAL_ADJUSTMENT, "a1", "1", "2026-11-05T05:00:00Z");
    entry("a", "s1", ShopCreditSource.MANUAL_ADJUSTMENT, "a2", "1", "2026-11-05T05:00:00Z");
    entry("c", "s1", ShopCreditSource.MANUAL_ADJUSTMENT, "a3", "1", "2026-11-09T05:00:00Z");

    assertThat(list(null, null, null, FROM, TO).getEntries()).extracting(AuditWalletRow::getEntryId)
        .containsExactly("c", "a", "b");
  }

  @Test
  void defaultsToLast30DaysAndRejectsBadRanges() {
    entry("e1", "s1", ShopCreditSource.MANUAL_ADJUSTMENT, "a1", "1", "2026-11-08T05:00:00Z");
    entry("e2", "s1", ShopCreditSource.MANUAL_ADJUSTMENT, "a2", "1", "2026-11-07T05:00:00Z");

    assertThat(list(null, null, null, null, null).getEntries()).extracting(AuditWalletRow::getEntryId)
        .containsExactly("e1");
    assertThatThrownBy(() -> list(null, null, null, TO, FROM)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> list(null, null, null, LocalDate.parse("2025-01-01"), TO))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void csvHasSpecColumnsAndCapsRows() {
    entry("e1", "s1", ShopCreditSource.ORDER_REDEMPTION, "o1", "30", "2026-11-05T05:00:00Z");

    String csv = new String(service.csv(FROM, TO, null, null, null), StandardCharsets.UTF_8);

    String[] lines = csv.split("\r\n");
    assertThat(lines[0]).contains("Entry ID,Created at,Shop ID,Shop,Source,Source ID,Reference ID,Amount");
    assertThat(lines[1]).contains("e1").contains("Shop s1").contains("ORDER_REDEMPTION").contains("o1");

    for (int i = 0; i < WalletAuditService.CSV_MAX_ROWS + 5; i++) {
      entry("x" + i, "s1", ShopCreditSource.MANUAL_ADJUSTMENT, "a" + i, "1", "2026-11-10T05:00:00Z");
    }
    assertThat(new String(service.csv(FROM, TO, null, null, null), StandardCharsets.UTF_8).split("\r\n"))
        .hasSize(WalletAuditService.CSV_MAX_ROWS + 1);
  }
}
