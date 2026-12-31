package com.inventory.plan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.DetailedException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ShopInfo;
import com.inventory.plan.api.port.StaffCountPort;
import com.inventory.plan.domain.model.AddOn;
import com.inventory.plan.domain.model.AddOnGrantType;
import com.inventory.plan.domain.model.AddOnVoucher;
import com.inventory.plan.domain.model.EntitlementSource;
import com.inventory.plan.domain.model.PaidTerm;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PricedCart;
import com.inventory.plan.domain.model.ShopEntitlements;
import com.inventory.plan.domain.model.UpgradeCredit;
import com.inventory.plan.domain.model.VoucherRejection;
import com.inventory.plan.domain.model.VoucherTarget;
import com.inventory.plan.domain.model.VoucherType;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.exception.VoucherRejectedException;
import com.inventory.plan.rest.dto.request.QuoteRequest;
import com.inventory.plan.rest.dto.response.AddOnResponse;
import com.inventory.plan.rest.dto.response.QuoteResponse;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.service.voucher.VoucherService;
import com.inventory.plan.service.wallet.WalletService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class OrderPricingServiceTest {

  @Mock
  private PlanRepository planRepository;

  @Mock
  private AddOnCatalogueService addOnCatalogue;

  @Mock
  private VoucherService voucherService;

  @Mock
  private WalletService walletService;

  @Mock
  private UpgradeCreditService upgradeCreditService;

  @Mock
  private PlanService planService;

  @Mock
  private ShopPort shopProvider;

  @Mock
  private EntitlementService entitlementService;

  @Mock
  private ShopAddOnService shopAddOnService;

  @Mock
  private StaffCountPort staffCount;

  @Mock
  private PlanTransactionRepository planTransactionRepository;

  @InjectMocks
  private StaffCoverage staffCoverage;

  @InjectMocks
  private OrderPricingService pricing;

  @BeforeEach
  void useTheRealStaffRules() {
    ReflectionTestUtils.setField(pricing, "staffCoverage", staffCoverage);
  }

  /** Pricing reads all codes at once; answer it from the per-code stubs below. */
  @org.junit.jupiter.api.BeforeEach
  void vouchersAnsweredPerCode() {
    Mockito.lenient().when(voucherService.requireUsableAll(
            ArgumentMatchers.anyCollection(), anyString()))
        .thenAnswer(inv -> {
          Map<String, AddOnVoucher> usable = new LinkedHashMap<>();
          for (Object code : (Collection<?>) inv.getArgument(0)) {
            usable.put((String) code, voucherService.requireUsable((String) code, inv.getArgument(1)));
          }
          return usable;
        });
  }

  @Test
  void pricesPlanAtItsYearlyPrice() {
    when(planRepository.findByCode("PROFESSIONAL")).thenReturn(Optional.of(plan("PROFESSIONAL", "9999", null)));

    QuoteResponse quote = pricing.quote("shop-1", request("PROFESSIONAL"));

    assertThat(quote.getItems()).singleElement().satisfies(item -> {
      assertThat(item.getType()).isEqualTo("PLAN");
      assertThat(item.getCode()).isEqualTo("PROFESSIONAL");
      assertThat(item.getName()).isEqualTo("Professional");
      assertThat(item.getQuantity()).isEqualTo(1);
      assertThat(item.getUnitPrice()).isEqualByComparingTo("9999");
      assertThat(item.getLineTotal()).isEqualByComparingTo("9999");
      assertThat(item.getItemSource()).isEqualTo("MANUAL");
    });
    assertThat(quote.getSubtotal()).isEqualByComparingTo("9999");
    assertThat(quote.getDiscountTotal()).isEqualByComparingTo("0");
    assertThat(quote.getWalletCredit()).isEqualByComparingTo("0");
    assertThat(quote.getGrandTotal()).isEqualByComparingTo("9999");
    assertThat(quote.isTaxInclusive()).isTrue();
    assertThat(quote.getCurrency()).isEqualTo("INR");
    assertThat(quote.getDurationMonths()).isEqualTo(12);
    assertThat(quote.getPricingVersion()).isEqualTo(3);
    assertThat(Duration.between(quote.getQuotedAt(), quote.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));
  }

  @Test
  void normalisesPlanCode() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan("STARTER", "6999", null)));

    assertThat(pricing.quote("shop-1", request("  starter ")).getGrandTotal()).isEqualByComparingTo("6999");
  }

  @Test
  void quoteAndCheckoutUseTheSamePrice() {
    Plan legacy = plan(null, null, "4999");

    assertThat(pricing.planPrice(legacy)).isEqualByComparingTo("4999");
    assertThat(pricing.planPrice(plan("X", "9999", "0"))).isEqualByComparingTo("9999");
  }

  @Test
  void unknownPlanIsNotFound() {
    when(planRepository.findByCode("GOLD")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> pricing.quote("shop-1", request("GOLD"))).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void deactivatedPlanIsNotFound() {
    Plan retired = plan("STARTER", "6999", null);
    retired.setActive(false);
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(retired));

    assertThatThrownBy(() -> pricing.quote("shop-1", request("STARTER"))).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void unpricedPlanIsNotForSale() {
    when(planRepository.findByCode("FREE")).thenReturn(Optional.of(plan("FREE", null, "0")));

    assertThatThrownBy(() -> pricing.quote("shop-1", request("FREE"))).isInstanceOf(ValidationException.class);
  }

  @Test
  void rejectsMissingPlanCodeAndNonYearlyDuration() {
    assertThatThrownBy(() -> pricing.quote("shop-1", request(" "))).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> pricing.quote("shop-1", null)).isInstanceOf(ValidationException.class);

    QuoteRequest twoYears = request("PROFESSIONAL");
    twoYears.setDurationMonths(24);
    assertThatThrownBy(() -> pricing.quote("shop-1", twoYears)).isInstanceOf(ValidationException.class);
    verify(planRepository, never()).findByCode(anyString());
  }

  @Test
  void pricesAddOnLinesFromTheCatalogue() {
    when(planRepository.findByCode("PROFESSIONAL")).thenReturn(Optional.of(plan("PROFESSIONAL", "9999", null)));
    when(addOnCatalogue.byCode(Set.of("MARKETING_MODULE", "ADDITIONAL_USER", "OCR_TOPUP_500"))).thenReturn(Map.of(
        "MARKETING_MODULE", addOn("MARKETING_MODULE", "1999", AddOnGrantType.FEATURE, PlanFeature.MARKETING, false, null),
        "ADDITIONAL_USER", addOn("ADDITIONAL_USER", "500", AddOnGrantType.SEATS, null, true, 50),
        "OCR_TOPUP_500", addOn("OCR_TOPUP_500", "199", AddOnGrantType.OCR_CREDITS, null, true, 20)));
    QuoteRequest request = request("PROFESSIONAL");
    request.setAddOns(List.of(
        new QuoteRequest.AddOnLine("marketing_module", null),
        new QuoteRequest.AddOnLine("ADDITIONAL_USER", 2),
        new QuoteRequest.AddOnLine("OCR_TOPUP_500", 1)));

    QuoteResponse quote = pricing.quote("shop-1", request);

    assertThat(quote.getItems()).extracting(QuoteResponse.QuoteItem::getType)
        .containsExactly("PLAN", "ADDON", "ADDON", "OCR_TOPUP");
    assertThat(quote.getItems().get(2).getLineTotal()).isEqualByComparingTo("1000");
    assertThat(quote.getSubtotal()).isEqualByComparingTo("13197");
    assertThat(quote.getGrandTotal()).isEqualByComparingTo("13197");
  }

  @Test
  void rejectsAddOnsThatDoNotApply() {
    Plan pro = plan("PROFESSIONAL", "9999", null);
    pro.setFeatures(Set.of(PlanFeature.ACCOUNTING));
    when(planRepository.findByCode("PROFESSIONAL")).thenReturn(Optional.of(pro));
    AddOn accounting = addOn("ACCOUNTING", "999", AddOnGrantType.FEATURE, PlanFeature.ACCOUNTING, false, null);
    AddOn marketing = addOn("MARKETING_MODULE", "1999", AddOnGrantType.FEATURE, PlanFeature.MARKETING, false, null);
    AddOn hidden = addOn("SALARY_MODULE", "1499", AddOnGrantType.FEATURE, PlanFeature.SALARY, false, null);
    hidden.setActive(false);
    AddOn seats = addOn("ADDITIONAL_USER", "500", AddOnGrantType.SEATS, null, true, 5);
    when(addOnCatalogue.byCode(ArgumentMatchers.anyCollection())).thenReturn(Map.of(
        "ACCOUNTING", accounting, "MARKETING_MODULE", marketing, "SALARY_MODULE", hidden, "ADDITIONAL_USER", seats));

    assertThatThrownBy(() -> pricing.quote("shop-1", withAddOn("ACCOUNTING", 1)))
        .isInstanceOf(ValidationException.class).hasMessageContaining("already includes");
    assertThatThrownBy(() -> pricing.quote("shop-1", withAddOn("MARKETING_MODULE", 2)))
        .isInstanceOf(ValidationException.class).hasMessageContaining("once per order");
    assertThatThrownBy(() -> pricing.quote("shop-1", withAddOn("ADDITIONAL_USER", 6)))
        .isInstanceOf(ValidationException.class).hasMessageContaining("At most 5");
    assertThatThrownBy(() -> pricing.quote("shop-1", withAddOn("ADDITIONAL_USER", 0)))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> pricing.quote("shop-1", withAddOn("SALARY_MODULE", 1)))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> pricing.quote("shop-1", withAddOn("NOPE", 1)))
        .isInstanceOf(ResourceNotFoundException.class);

    QuoteRequest repeated = request("PROFESSIONAL");
    repeated.setAddOns(List.of(new QuoteRequest.AddOnLine("ADDITIONAL_USER", 1), new QuoteRequest.AddOnLine("additional_user", 1)));
    assertThatThrownBy(() -> pricing.quote("shop-1", repeated)).hasMessageContaining("more than once");
  }

  @Test
  void seatAddOnIsRejectedForUnlimitedPlans() {
    Plan enterprise = plan("ENTERPRISE", "19999", null);
    enterprise.setUnlimited(true);
    when(planRepository.findByCode("ENTERPRISE")).thenReturn(Optional.of(enterprise));
    when(addOnCatalogue.byCode(Set.of("ADDITIONAL_USER"))).thenReturn(Map.of(
        "ADDITIONAL_USER", addOn("ADDITIONAL_USER", "500", AddOnGrantType.SEATS, null, true, 50)));
    QuoteRequest request = request("ENTERPRISE");
    request.setAddOns(List.of(new QuoteRequest.AddOnLine("ADDITIONAL_USER", 1)));

    assertThatThrownBy(() -> pricing.quote("shop-1", request)).hasMessageContaining("unlimited users");
  }

  /** Owner decision 2026-11-30: a voucher never puts an add-on in the cart; the shopper picks it. */
  @Test
  void aVoucherForAnAddOnNotInTheCartIsRefused() {
    proWithMarketingAddOn();
    when(voucherService.requireUsable("MKT-9F3K2P", "shop-1")).thenReturn(voucher("MKT-9F3K2P", VoucherType.FREE_ADDON, null));
    QuoteRequest request = request("PROFESSIONAL");
    request.setVoucherCodes(List.of("mkt-9f3k2p"));

    assertThatThrownBy(() -> pricing.quote("shop-1", request))
        .isInstanceOf(VoucherRejectedException.class)
        .hasMessageContaining("Add MARKETING_MODULE to use it");
  }

  @Test
  void freeVoucherForASelectedAddOnZeroesThatLineAndKeepsItManual() {
    proWithMarketingAddOn();
    when(voucherService.requireUsable("MKT-9F3K2P", "shop-1")).thenReturn(voucher("MKT-9F3K2P", VoucherType.FREE_ADDON, null));
    QuoteRequest request = withAddOn("MARKETING_MODULE", 1);
    request.setVoucherCodes(List.of("MKT-9F3K2P"));

    QuoteResponse quote = pricing.quote("shop-1", request);

    assertThat(quote.getItems()).hasSize(2);
    assertThat(quote.getItems().get(1).getItemSource()).isEqualTo("MANUAL");
    assertThat(quote.getItems().get(1).getLineTotal()).isEqualByComparingTo("0");
    assertThat(quote.getGrandTotal()).isEqualByComparingTo("9999");
  }

  @Test
  void percentAndFlatVouchersDiscountTheLine() {
    proWithMarketingAddOn();
    when(voucherService.requireUsable("MKT-HALF", "shop-1"))
        .thenReturn(voucher("MKT-HALF", VoucherType.PERCENT_OFF, new BigDecimal("50")));
    QuoteRequest request = withAddOn("MARKETING_MODULE", 1);
    request.setVoucherCodes(List.of("MKT-HALF"));

    assertThat(pricing.quote("shop-1", request).getGrandTotal()).isEqualByComparingTo("10998.50");

    when(voucherService.requireUsable("MKT-FLAT", "shop-1"))
        .thenReturn(voucher("MKT-FLAT", VoucherType.FLAT_OFF, new BigDecimal("5000")));
    request.setVoucherCodes(List.of("MKT-FLAT"));
    assertThat(pricing.quote("shop-1", request).getGrandTotal()).isEqualByComparingTo("9999");
  }

  @Test
  void voucherRejectionsAreTyped() {
    Plan pro = plan("PROFESSIONAL", "9999", null);
    pro.setFeatures(Set.of(PlanFeature.MARKETING));
    when(planRepository.findByCode("PROFESSIONAL")).thenReturn(Optional.of(pro));
    when(addOnCatalogue.byCode(Set.of("MARKETING_MODULE"))).thenReturn(Map.of("MARKETING_MODULE",
        addOn("MARKETING_MODULE", "1999", AddOnGrantType.FEATURE, PlanFeature.MARKETING, false, null)));
    when(voucherService.requireUsable("MKT-9F3K2P", "shop-1")).thenReturn(voucher("MKT-9F3K2P", VoucherType.FREE_ADDON, null));
    QuoteRequest request = request("PROFESSIONAL");
    request.setVoucherCodes(List.of("MKT-9F3K2P"));

    assertThatThrownBy(() -> pricing.quote("shop-1", request))
        .isInstanceOfSatisfying(VoucherRejectedException.class,
            e -> assertThat(e.getReason()).isEqualTo(VoucherRejection.NOT_APPLICABLE_TO_CART));
  }

  @Test
  void oneVoucherPerLine() {
    proWithMarketingAddOn();
    when(voucherService.requireUsable("MKT-A", "shop-1")).thenReturn(voucher("MKT-A", VoucherType.FREE_ADDON, null));
    when(voucherService.requireUsable("MKT-B", "shop-1")).thenReturn(voucher("MKT-B", VoucherType.FREE_ADDON, null));
    QuoteRequest request = request("PROFESSIONAL");
    request.setVoucherCodes(List.of("MKT-A", "MKT-B"));

    assertThatThrownBy(() -> pricing.quote("shop-1", request))
        .isInstanceOfSatisfying(VoucherRejectedException.class,
            e -> assertThat(e.getReason()).isEqualTo(VoucherRejection.NOT_APPLICABLE_TO_CART));
  }

  @Test
  void vouchersNeedAShopAndDistinctCodes() {
    when(planRepository.findByCode("PROFESSIONAL")).thenReturn(Optional.of(plan("PROFESSIONAL", "9999", null)));
    QuoteRequest request = request("PROFESSIONAL");
    request.setVoucherCodes(List.of("MKT-A"));
    assertThatThrownBy(() -> pricing.quote(null, request)).isInstanceOf(ValidationException.class);

    request.setVoucherCodes(List.of("MKT-A", "mkt-a"));
    assertThatThrownBy(() -> pricing.quote("shop-1", request)).hasMessageContaining("more than once");
  }

  private void proWithMarketingAddOn() {
    when(planRepository.findByCode("PROFESSIONAL")).thenReturn(Optional.of(plan("PROFESSIONAL", "9999", null)));
    AddOn marketing = addOn("MARKETING_MODULE", "1999", AddOnGrantType.FEATURE, PlanFeature.MARKETING, false, null);
    Mockito.lenient().when(addOnCatalogue.byCode(List.of("MARKETING_MODULE")))
        .thenReturn(Map.of("MARKETING_MODULE", marketing));
    Mockito.lenient().when(addOnCatalogue.byCode(Set.of("MARKETING_MODULE")))
        .thenReturn(Map.of("MARKETING_MODULE", marketing));
  }

  private static AddOnVoucher voucher(String code, VoucherType type, BigDecimal value) {
    return AddOnVoucher.builder().code(code).addOnCode("MARKETING_MODULE").type(type).value(value).quantity(1).build();
  }

  private static QuoteRequest withAddOn(String code, int quantity) {
    QuoteRequest request = request("PROFESSIONAL");
    request.setAddOns(List.of(new QuoteRequest.AddOnLine(code, quantity)));
    return request;
  }

  private static AddOn addOn(String code, String price, AddOnGrantType type, PlanFeature feature,
      boolean stackable, Integer maxQuantity) {
    return AddOn.builder().code(code).name(code).price(new BigDecimal(price)).grantType(type)
        .grantsFeature(feature).stackable(stackable).maxQuantity(maxQuantity).active(true).build();
  }

  /** Owner decision 2026-12-04: only vouchers lower an order, so a wallet request is ignored. */
  @Test
  void walletCreditIsNeverSpentAtCheckout() {
    when(planRepository.findByCode("PROFESSIONAL")).thenReturn(Optional.of(plan("PROFESSIONAL", "9999", null)));

    QuoteResponse quote = pricing.quote("shop-1", request("PROFESSIONAL"));

    assertThat(quote.getWalletCredit()).isEqualByComparingTo("0");
    assertThat(quote.getGrandTotal()).isEqualByComparingTo("9999");
    verify(walletService, never()).available(anyString());
  }

  /** Upgrade mid-term: the unused value of the current plan comes off last (owner decision 2026-11-29). */
  @Test
  void anUpgradeTakesTheUnusedCreditOffTheTotal() {
    when(planRepository.findByCode("ENTERPRISE")).thenReturn(Optional.of(plan("ENTERPRISE", "13999", null)));
    when(upgradeCreditService.creditFor(eq("shop-1"), any(), any())).thenReturn(Optional.of(
        new UpgradeCredit(new BigDecimal("5478.90"), "PROFESSIONAL", "Professional", 200)));

    QuoteResponse quote = pricing.quote("shop-1", request("ENTERPRISE"));

    assertThat(quote.getSubtotal()).isEqualByComparingTo("13999");
    assertThat(quote.getUpgradeCredit()).isEqualByComparingTo("5478.90");
    assertThat(quote.getUpgradeFromPlanName()).isEqualTo("Professional");
    assertThat(quote.getUpgradeDaysLeft()).isEqualTo(200L);
    assertThat(quote.getGrandTotal()).isEqualByComparingTo("8520.10");
  }

  /** A credit worth more than what is left to pay stops at zero: the order is then paid without the gateway. */
  @Test
  void anUpgradeCreditNeverTakesTheTotalBelowZero() {
    when(planRepository.findByCode("ENTERPRISE")).thenReturn(Optional.of(plan("ENTERPRISE", "13999", null)));
    when(upgradeCreditService.creditFor(eq("shop-1"), any(), any())).thenReturn(Optional.of(
        new UpgradeCredit(new BigDecimal("20000"), "PROFESSIONAL", "Professional", 300)));

    QuoteResponse quote = pricing.quote("shop-1", request("ENTERPRISE"));

    assertThat(quote.getUpgradeCredit()).isEqualByComparingTo("13999");
    assertThat(quote.getGrandTotal()).isEqualByComparingTo("0");
  }

  @Test
  void quotingOnlyReads() {
    when(planRepository.findByCode("PROFESSIONAL")).thenReturn(Optional.of(plan("PROFESSIONAL", "9999", null)));

    pricing.quote("shop-1", request("PROFESSIONAL"));

    verify(planRepository).findByCode("PROFESSIONAL");
    verifyNoMoreInteractions(planRepository);
  }

  @Test
  void planVoucherDiscountsPlanLine() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("7999")));
    when(voucherService.requireUsable("PLAN-1K", "shop-1"))
        .thenReturn(planVoucher("PLAN-1K", "STARTER", "1000"));
    QuoteRequest request = request("STARTER");
    request.setVoucherCodes(List.of("PLAN-1K"));

    QuoteResponse quote = pricing.quote("shop-1", request);

    QuoteResponse.QuoteItem line = quote.getItems().get(0);
    assertThat(line.getDiscount()).isEqualByComparingTo("1000");
    assertThat(line.getLineTotal()).isEqualByComparingTo("6999");
    assertThat(line.getVoucherCode()).isEqualTo("PLAN-1K");
    assertThat(line.getItemSource()).isEqualTo("MANUAL");
    assertThat(quote.getGrandTotal()).isEqualByComparingTo("6999");
  }

  @Test
  void planVoucherForOtherPlanRejected() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("7999")));
    when(planRepository.findByCode("GROWTH")).thenReturn(Optional.of(plan("GROWTH", "9999", null)));
    when(voucherService.requireUsable("PLAN-1K", "shop-1"))
        .thenReturn(planVoucher("PLAN-1K", "GROWTH", "1000"));
    QuoteRequest request = request("STARTER");
    request.setVoucherCodes(List.of("PLAN-1K"));

    assertThatThrownBy(() -> pricing.quote("shop-1", request))
        .isInstanceOfSatisfying(VoucherRejectedException.class, e -> {
          assertThat(e.getReason()).isEqualTo(VoucherRejection.NOT_APPLICABLE_TO_CART);
          assertThat(e.getMessage()).isEqualTo("Voucher PLAN-1K is for Growth, not Starter.");
        });
  }

  @Test
  void planVoucherOnLegacyPlanWithoutCodeRejectedNotCrashed() {
    Plan legacy = plan(null, null, "4999");
    when(voucherService.requireUsable("PLAN-1K", "shop-1"))
        .thenReturn(planVoucher("PLAN-1K", "STARTER", "1000"));
    QuoteRequest request = new QuoteRequest();
    request.setVoucherCodes(List.of("PLAN-1K"));

    assertThatThrownBy(() -> pricing.price(legacy, request, "shop-1"))
        .isInstanceOfSatisfying(VoucherRejectedException.class,
            e -> assertThat(e.getReason()).isEqualTo(VoucherRejection.NOT_APPLICABLE_TO_CART));
  }

  @Test
  void planVoucherCappedAfterPriceChange() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("5999")));
    when(voucherService.requireUsable("PLAN-3K", "shop-1"))
        .thenReturn(planVoucher("PLAN-3K", "STARTER", "3000"));
    QuoteRequest request = request("STARTER");
    request.setVoucherCodes(List.of("PLAN-3K"));

    QuoteResponse.QuoteItem line = pricing.quote("shop-1", request).getItems().get(0);

    assertThat(line.getDiscount()).isEqualByComparingTo("1000");
    assertThat(line.getLineTotal()).isEqualByComparingTo("4999");
  }

  @Test
  void planVoucherWithNothingLeftRejected() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("4999")));
    when(voucherService.requireUsable("PLAN-1K", "shop-1"))
        .thenReturn(planVoucher("PLAN-1K", "STARTER", "1000"));
    QuoteRequest request = request("STARTER");
    request.setVoucherCodes(List.of("PLAN-1K"));

    assertThatThrownBy(() -> pricing.quote("shop-1", request))
        .isInstanceOfSatisfying(VoucherRejectedException.class, e -> {
          assertThat(e.getReason()).isEqualTo(VoucherRejection.NOT_APPLICABLE_TO_CART);
          assertThat(e.getMessage()).isEqualTo("Voucher PLAN-1K gives no discount on Starter right now.");
        });
  }

  @Test
  void secondPlanVoucherRejected() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("7999")));
    when(voucherService.requireUsable("PLAN-A", "shop-1")).thenReturn(planVoucher("PLAN-A", "STARTER", "500"));
    when(voucherService.requireUsable("PLAN-B", "shop-1")).thenReturn(planVoucher("PLAN-B", "STARTER", "500"));
    QuoteRequest request = request("STARTER");
    request.setVoucherCodes(List.of("PLAN-A", "PLAN-B"));

    assertThatThrownBy(() -> pricing.quote("shop-1", request))
        .isInstanceOfSatisfying(VoucherRejectedException.class, e -> {
          assertThat(e.getReason()).isEqualTo(VoucherRejection.NOT_APPLICABLE_TO_CART);
          assertThat(e.getMessage()).isEqualTo("Starter already has voucher PLAN-A");
        });
  }

  @Test
  void percentPlanVoucherDiscountsPlanLine() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("7999")));
    AddOnVoucher ten = planVoucher("PLAN-10", "STARTER", "10");
    ten.setType(VoucherType.PERCENT_OFF);
    when(voucherService.requireUsable("PLAN-10", "shop-1")).thenReturn(ten);
    QuoteRequest request = request("STARTER");
    request.setVoucherCodes(List.of("PLAN-10"));

    QuoteResponse.QuoteItem line = pricing.quote("shop-1", request).getItems().get(0);

    assertThat(line.getDiscount()).isEqualByComparingTo("799.90");
    assertThat(line.getLineTotal()).isEqualByComparingTo("7199.10");
  }

  @Test
  void aMedicalShopCannotQuoteOrCheckOutAnHrPlan() {
    shopOfType("medical");
    Plan attendance = hrPlan("HR_ATTENDANCE");
    when(planRepository.findByCode("HR_ATTENDANCE")).thenReturn(Optional.of(attendance));

    assertThatThrownBy(() -> pricing.quote("shop-1", request("HR_ATTENDANCE")))
        .isInstanceOf(ResourceNotFoundException.class);
    // checkout charges through price()
    assertThatThrownBy(() -> pricing.price(attendance, request("HR_ATTENDANCE"), "shop-1"))
        .isInstanceOf(ResourceNotFoundException.class);

    // an HR add-on code posted with a normal plan
    when(addOnCatalogue.byCode(Set.of("HR_ATTENDANCE_STAFF"))).thenReturn(Map.of("HR_ATTENDANCE_STAFF",
        staffAddOn("HR_ATTENDANCE_STAFF", "HR_ATTENDANCE")));
    assertThatThrownBy(() -> pricing.price(plan("STARTER", "6999", null),
        withAddOn("HR_ATTENDANCE_STAFF", 1), "shop-1"))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void anHrShopCannotBuyANormalPlanOrAddOn() {
    shopOfType("hr");
    assertThatThrownBy(() -> pricing.price(plan("STARTER", "6999", null), request("STARTER"), "shop-1"))
        .isInstanceOf(ResourceNotFoundException.class);

    when(addOnCatalogue.byCode(Set.of("ADDITIONAL_USER"))).thenReturn(Map.of("ADDITIONAL_USER",
        addOn("ADDITIONAL_USER", "500", AddOnGrantType.SEATS, null, true, 5)));
    assertThatThrownBy(() -> pricing.price(hrPlan("HR_ATTENDANCE"), withAddOn("ADDITIONAL_USER", 1), "shop-1"))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void aStaffAddOnIsListedOnlyForItsOwnPlan() {
    Plan attendance = hrPlan("HR_ATTENDANCE");
    Plan salary = hrPlan("HR_SALARY");
    AddOn staff = staffAddOn("HR_ATTENDANCE_STAFF", "HR_ATTENDANCE");
    AddOn normal = addOn("ADDITIONAL_USER", "500", AddOnGrantType.SEATS, null, true, 5);
    when(planRepository.findByCode("HR_ATTENDANCE")).thenReturn(Optional.of(attendance));
    when(planRepository.findByCode("HR_SALARY")).thenReturn(Optional.of(salary));
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan("STARTER", "6999", null)));
    when(addOnCatalogue.activeAddOns()).thenReturn(List.of(staff, normal));
    Mockito.lenient().when(addOnCatalogue.toOption(any(), any())).thenAnswer(inv -> {
      AddOnResponse response = new AddOnResponse();
      response.setCode(inv.<AddOn>getArgument(0).getCode());
      return response;
    });

    assertThat(pricing.addOnOptionsForPlan("HR_ATTENDANCE")).extracting(AddOnResponse::getCode)
        .containsExactly("HR_ATTENDANCE_STAFF");
    assertThat(pricing.addOnOptionsForPlan("HR_SALARY")).isEmpty();
    assertThat(pricing.addOnOptionsForPlan("STARTER")).extracting(AddOnResponse::getCode)
        .containsExactly("ADDITIONAL_USER");

    // the signed-in shop's top-up list follows its business type and current plan
    shopOfType("hr");
    when(entitlementService.paidTerm("shop-1")).thenReturn(Optional.of(new PaidTerm("HR_SALARY", Instant.now())));
    when(planRepository.findById("HR_SALARY")).thenReturn(Optional.of(salary));
    assertThat(pricing.addOnOptionsForShop("shop-1")).isEmpty();

    // and buying it on the other HR plan is refused
    when(addOnCatalogue.byCode(Set.of("HR_ATTENDANCE_STAFF"))).thenReturn(Map.of("HR_ATTENDANCE_STAFF", staff));
    assertThatThrownBy(() -> pricing.price(salary, withAddOn("HR_ATTENDANCE_STAFF", 1), "shop-1"))
        .isInstanceOf(ValidationException.class);
  }

  private static Plan starter(String arcPrice) {
    Plan plan = plan("STARTER", arcPrice, null);
    plan.setBasePrice(new BigDecimal("4999"));
    return plan;
  }

  private static AddOnVoucher planVoucher(String code, String planCode, String flat) {
    return AddOnVoucher.builder().code(code).target(VoucherTarget.PLAN).planCode(planCode)
        .type(VoucherType.FLAT_OFF).value(new BigDecimal(flat)).quantity(1).build();
  }

  private static QuoteRequest request(String planCode) {
    QuoteRequest request = new QuoteRequest();
    request.setPlanCode(planCode);
    return request;
  }

  private static Plan plan(String code, String arcPrice, String price) {
    Plan plan = new Plan();
    plan.setCode(code);
    plan.setPlanName(code == null ? "Legacy" : code.charAt(0) + code.substring(1).toLowerCase());
    plan.setArcPrice(arcPrice == null ? null : new BigDecimal(arcPrice));
    plan.setPrice(price == null ? null : new BigDecimal(price));
    return plan;
  }

  private void shopOfType(String verticalId) {
    when(shopProvider.getShop("shop-1"))
        .thenReturn(Optional.of(new ShopInfo("shop-1", null, null, verticalId)));
  }

  private static Plan hrPlan(String code) {
    Plan hr = plan(code, "1999", null);
    hr.setId(code);
    hr.setVerticalId("hr");
    return hr;
  }

  private static AddOn staffAddOn(String code, String planCode) {
    AddOn staff = addOn(code, "100", AddOnGrantType.STAFF, null, true, null);
    staff.setVerticalId("hr");
    staff.setPlanCode(planCode);
    return staff;
  }

  @Test
  void eightStaffNeedFiveExtra() {
    Plan attendance = attendanceWithStaff(8);

    assertThatThrownBy(() -> pricing.price(attendance, request("HR_ATTENDANCE"), "shop-1"))
        .isInstanceOfSatisfying(DetailedException.class, e -> {
          assertThat(e.getErrorCode()).isEqualTo(ErrorCode.STAFF_NOT_COVERED);
          assertThat(e.getMessage()).isEqualTo("You have 8 staff. Add 5 extra staff, or mark some as left.");
          assertThat(e.getDetails()).containsOnly(Map.entry("counted", 8), Map.entry("needed", 8),
              Map.entry("included", 3), Map.entry("extraNeeded", 5));
        });
  }

  @Test
  void fourExtraStaffDoNotCoverEight() {
    Plan attendance = attendanceWithStaff(8);

    assertThatThrownBy(() -> pricing.price(attendance, withExtraStaff(4), "shop-1"))
        .isInstanceOfSatisfying(DetailedException.class,
            e -> assertThat(e.getDetails()).containsEntry("extraNeeded", 5));
  }

  @Test
  void fiveExtraStaffCost750() {
    Plan attendance = attendanceWithStaff(8);

    PricedCart cart = pricing.price(attendance, withExtraStaff(5), "shop-1");

    assertThat(cart.grandTotal()).isEqualByComparingTo("2750.00");
    assertThat(cart.items().get(1)).satisfies(line -> {
      assertThat(line.getQuantity()).isEqualTo(5);
      assertThat(line.getYears()).isEqualTo(1);
      assertThat(line.getPlanCode()).isEqualTo("HR_ATTENDANCE");
      assertThat(line.getLineTotal()).isEqualByComparingTo("750.00");
    });
  }

  @Test
  void anEarlyRenewalMustKeepTheCurrentAllowance() {
    Plan attendance = attendanceWithStaff(4);
    when(planService.isEarlyRenewal("shop-1", attendance)).thenReturn(true, false);
    when(entitlementService.compute(eq("shop-1"), any())).thenReturn(new ShopEntitlements("shop-1", "HR_ATTENDANCE",
        "HR_ATTENDANCE", EntitlementSource.PLAN, Set.of(), null, null, null, Set.of(), "hr", 8));

    assertThatThrownBy(() -> pricing.price(attendance, withExtraStaff(1), "shop-1"))
        .isInstanceOfSatisfying(DetailedException.class, e -> {
          assertThat(e.getErrorCode()).isEqualTo(ErrorCode.STAFF_NOT_COVERED);
          assertThat(e.getDetails()).containsEntry("counted", 4).containsEntry("needed", 8)
              .containsEntry("extraNeeded", 5);
        });

    // the same cart once the plan has ended
    assertThat(pricing.price(attendance, withExtraStaff(1), "shop-1").grandTotal()).isEqualByComparingTo("2150.00");
  }

  @Test
  void anUpgradeNeedsOnlyTheCountedStaff() {
    Plan attendance = attendanceWithStaff(4);
    when(planService.isEarlyRenewal("shop-1", attendance)).thenReturn(false);

    assertThat(pricing.price(attendance, withExtraStaff(1), "shop-1").items()).hasSize(2);
    verify(entitlementService, never()).compute(any(), any());
  }

  @Test
  void normalCartsArePricedAsBefore() {
    when(planRepository.findByCode("PROFESSIONAL")).thenReturn(Optional.of(plan("PROFESSIONAL", "9999", null)));
    when(addOnCatalogue.byCode(Set.of("ADDITIONAL_USER"))).thenReturn(Map.of("ADDITIONAL_USER",
        addOn("ADDITIONAL_USER", "500", AddOnGrantType.SEATS, null, true, 5)));

    QuoteResponse quote = pricing.quote("shop-1", withAddOn("ADDITIONAL_USER", 3));

    assertThat(quote.getGrandTotal()).isEqualByComparingTo("11499");
    assertThat(quote.getItems()).allSatisfy(item -> assertThat(item.getYears()).isNull());
    assertThat(quote.getItems().get(1).getGrossAmount()).isEqualByComparingTo("1500");
    verifyNoInteractions(staffCount, planTransactionRepository);
    verify(planService, never()).isEarlyRenewal(any(), any());
  }

  /** An HR shop with this many counted staff, and the ₹2,000 plan that includes 3. */
  private Plan attendanceWithStaff(int counted) {
    shopOfType("hr");
    when(staffCount.countedStaff("shop-1")).thenReturn(counted);
    AddOn extra = staffAddOn("HR_ATTENDANCE_STAFF", "HR_ATTENDANCE");
    extra.setPrice(new BigDecimal("150"));
    Mockito.lenient().when(addOnCatalogue.byCode(Set.of("HR_ATTENDANCE_STAFF")))
        .thenReturn(Map.of("HR_ATTENDANCE_STAFF", extra));
    Plan attendance = hrPlan("HR_ATTENDANCE");
    attendance.setArcPrice(new BigDecimal("2000"));
    attendance.setStaffLimit(3);
    return attendance;
  }

  private static QuoteRequest withExtraStaff(int quantity) {
    return withAddOn("HR_ATTENDANCE_STAFF", quantity);
  }

  @Test
  void aZeroDiscountVoucherWithACutIsAcceptedAtFullPrice() {
    when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(starter("7999")));
    AddOnVoucher cut = planVoucher("CUT", "STARTER", "0");
    cut.setCutBrokerId("b1");
    when(voucherService.requireUsable("CUT", "shop-1")).thenReturn(cut);
    when(voucherService.requireUsable("PLAIN", "shop-1")).thenReturn(planVoucher("PLAIN", "STARTER", "0"));
    QuoteRequest request = request("STARTER");
    request.setVoucherCodes(List.of("CUT"));

    QuoteResponse quote = pricing.quote("shop-1", request);

    // the code stays on the line, which is what reserves and redeems the voucher
    assertThat(quote.getItems().get(0).getVoucherCode()).isEqualTo("CUT");
    assertThat(quote.getItems().get(0).getLineTotal()).isEqualByComparingTo("7999");
    assertThat(quote.getGrandTotal()).isEqualByComparingTo("7999");

    request.setVoucherCodes(List.of("PLAIN"));
    assertThatThrownBy(() -> pricing.quote("shop-1", request)).isInstanceOf(VoucherRejectedException.class);
  }
}
