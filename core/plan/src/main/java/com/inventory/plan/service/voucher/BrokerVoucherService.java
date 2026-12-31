package com.inventory.plan.service.voucher;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.AddOnVoucher;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.VoucherTarget;
import com.inventory.plan.domain.model.VoucherType;
import com.inventory.plan.domain.repository.AddOnVoucherRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.rest.dto.request.BrokerVoucherCreateRequest;
import com.inventory.plan.rest.dto.request.PlanVoucherPreviewRequest;
import com.inventory.plan.rest.dto.response.BrokerVoucherPreviewResponse;
import com.inventory.plan.rest.dto.response.BrokerVoucherResponse;
import com.inventory.plan.utils.PlanScope;
import com.inventory.plan.utils.PlanUtils;
import com.inventory.plan.utils.PlanVoucherCheck;
import com.inventory.plan.utils.PlanVoucherPricing;
import com.inventory.plan.validation.VoucherAdminValidator;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerRulesApi;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.api.SellRight;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Plan vouchers made by brokers. A voucher is only accepted inside the broker's current effective
 * selling rights and never below the plan's base price; {@link BrokerVoucherGate} checks the same at checkout.
 */
@Service
public class BrokerVoucherService {

  static final String TARGET_TYPE = "ADD_ON_VOUCHER";
  static final String ADMIN = "ADMIN";
  static final String HR_PLAN = "Only an admin can make vouchers for an HR plan";
  static final String ADMIN_OFF = "An admin turned this voucher off; ask them to turn it on";
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  @Autowired
  private BrokerDirectory brokerDirectory;
  @Autowired
  private BrokerRulesApi brokerRulesApi;
  @Autowired
  private PlanRepository planRepository;
  @Autowired
  private AddOnVoucherRepository voucherRepository;
  @Autowired
  private MongoTemplate mongoTemplate;
  @Autowired
  private VoucherAdminValidator validator;
  @Autowired
  private AuditService auditService;

  Clock clock = Clock.systemUTC();

  public BrokerVoucherResponse create(String brokerId, BrokerVoucherCreateRequest request) {
    requireApproved(brokerId);
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    validateDiscount(request.getPlanCode(), request.getType(), request.getValue());
    if (request.getMaxRedemptions() != null && request.getMaxRedemptions() < 1) {
      throw new ValidationException("Max redemptions must be at least 1");
    }
    if (request.getValidFrom() != null && request.getValidTo() != null
        && !request.getValidTo().isAfter(request.getValidFrom())) {
      throw new ValidationException("Valid-to must be after valid-from");
    }
    String planCode = request.getPlanCode().trim().toUpperCase(Locale.ROOT);
    Plan plan = VoucherCodes.requireSellablePlan(planRepository, planCode);
    PlanVoucherCheck check = PlanVoucherPricing.check(request.getType(), request.getValue(), plan);
    String problem = problem(brokerId, plan, check);
    if (problem != null) {
      throw new ValidationException(problem);
    }
    Instant now = clock.instant();
    String letters = planCode.replaceAll("[^A-Z0-9]", "");
    AddOnVoucher saved = VoucherCodes.insertWithGeneratedCode(mongoTemplate, AddOnVoucher.builder()
        .target(VoucherTarget.PLAN)
        .planCode(planCode)
        .type(request.getType())
        .value(request.getValue())
        .quantity(1)
        .maxRedemptions(request.getMaxRedemptions())
        .singleUsePerShop(true)
        .validFrom(request.getValidFrom())
        .validTo(request.getValidTo())
        .active(true)
        .note(request.getNote())
        .brokerId(brokerId)
        .createdByUserId("broker:" + brokerId)
        .createdAt(now)
        .updatedAt(now)
        .build(), letters.substring(0, Math.min(3, letters.length())));
    audit(brokerId, "BROKER_VOUCHER_CREATED", saved.getId(), Map.of("code", saved.getCode(), "planCode", planCode,
        "type", request.getType(), "value", request.getValue()));
    return toResponse(saved, plan.getPlanName());
  }

  /** Same figures as the admin preview plus the broker's limit; reports a problem instead of throwing. */
  public BrokerVoucherPreviewResponse preview(String brokerId, PlanVoucherPreviewRequest request) {
    requireApproved(brokerId);
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    validateDiscount(request.getPlanCode(), request.getType(), request.getValue());
    String planCode = request.getPlanCode().trim().toUpperCase(Locale.ROOT);
    Plan plan = VoucherCodes.requireSellablePlan(planRepository, planCode);
    PlanVoucherCheck check = PlanVoucherPricing.check(request.getType(), request.getValue(), plan);
    String problem = problem(brokerId, plan, check);
    Optional<SellRight> right = rightFor(brokerId, planCode);
    return BrokerVoucherPreviewResponse.builder()
        .planCode(planCode)
        .planName(plan.getPlanName())
        .price(check.price())
        .discount(check.discount())
        .priceAfter(check.priceAfter())
        .maxDiscountPercent(right.map(SellRight::maxDiscountPercent).orElse(null))
        .maxDiscountAmount(right.map(r -> maxAmount(plan, r)).orElse(null))
        .withinRights(problem == null)
        .message(problem)
        .build();
  }

  public List<BrokerVoucherResponse> list(String brokerId) {
    return voucherRepository.findByBrokerIdOrderByCreatedAtDesc(brokerId).stream()
        .map(v -> toResponse(v, null)).toList();
  }

  /** Counters are never rewritten: only the flag changes. */
  public void setActive(String brokerId, String voucherId, boolean active) {
    requireApproved(brokerId, "manage");
    AddOnVoucher voucher = voucherRepository.findById(voucherId)
        .filter(v -> brokerId.equals(v.getBrokerId()))
        .orElseThrow(() -> new ResourceNotFoundException("Voucher", "id", voucherId));
    if (active && ADMIN.equals(voucher.getDeactivatedByType())) {
      throw new ValidationException(ADMIN_OFF);
    }
    Update update = new Update().set("active", active).set("updatedAt", clock.instant());
    // the filter repeats the admin check so an admin deactivating meanwhile still wins
    Criteria filter = Criteria.where("_id").is(voucher.getId());
    if (active) {
      filter.and("deactivatedByType").ne(ADMIN);
      update.unset("deactivatedByType").unset("deactivatedById");
    } else {
      update.set("deactivatedByType", "BROKER").set("deactivatedById", brokerId);
    }
    if (mongoTemplate.updateFirst(new Query(filter), update, AddOnVoucher.class).getMatchedCount() != 1) {
      throw new ValidationException(ADMIN_OFF);
    }
    audit(brokerId, active ? "BROKER_VOUCHER_ACTIVATED" : "BROKER_VOUCHER_DEACTIVATED", voucher.getId(),
        Map.of("code", voucher.getCode()));
  }

  /** Checked without any cut fields: a broker cut is an admin's to give. */
  private void validateDiscount(String planCode, VoucherType type, BigDecimal value) {
    validator.validatePlanPreview(PlanVoucherPreviewRequest.builder().planCode(planCode).type(type).value(value).build());
  }

  /** Null when the voucher is allowed; otherwise the reason, in the broker's words. */
  private String problem(String brokerId, Plan plan, PlanVoucherCheck check) {
    if (PlanScope.isHr(plan.getVerticalId())) {
      return HR_PLAN;
    }
    Optional<SellRight> right = rightFor(brokerId, plan.getCode());
    if (right.isEmpty()) {
      return "You cannot sell " + plan.getCode();
    }
    BigDecimal max = maxAmount(plan, right.get());
    if (check.discount().compareTo(max) > 0) {
      return "Most you can give on " + plan.getPlanName() + " is " + PlanUtils.rupees(max);
    }
    return check.allowed() ? null : PlanVoucherPricing.belowFloorMessage(plan, check);
  }

  private Optional<SellRight> rightFor(String brokerId, String planCode) {
    return brokerRulesApi.effectiveSellRights(brokerId).stream()
        .filter(r -> r.planCode().equals(planCode)).findFirst();
  }

  /** The rupees a right allows: its percent of the room above the base price (100% is the base price). */
  static BigDecimal maxAmount(Plan plan, SellRight right) {
    return PlanVoucherPricing.room(plan).multiply(right.maxDiscountPercent())
        .divide(HUNDRED, 2, RoundingMode.HALF_UP);
  }

  private void requireApproved(String brokerId) {
    requireApproved(brokerId, "create");
  }

  private void requireApproved(String brokerId, String verb) {
    boolean approved = brokerDirectory.find(brokerId).map(b -> b.status() == BrokerStatus.APPROVED).orElse(false);
    if (!approved) {
      throw new ValidationException("Only approved brokers can " + verb + " vouchers");
    }
  }

  private BrokerVoucherResponse toResponse(AddOnVoucher v, String planName) {
    return BrokerVoucherResponse.builder()
        .id(v.getId()).code(v.getCode()).planCode(v.getPlanCode()).planName(planName)
        .type(v.getType()).value(v.getValue()).maxRedemptions(v.getMaxRedemptions())
        .reservedCount(v.getReservedCount()).redemptionCount(v.getRedemptionCount())
        .validFrom(v.getValidFrom()).validTo(v.getValidTo()).active(v.isActive())
        .note(v.getNote()).createdAt(v.getCreatedAt())
        .build();
  }

  private void audit(String brokerId, String action, String targetId, Map<String, Object> after) {
    auditService.record(AuditEntry.builder()
        .actorUserId(brokerId)
        .actorType(AuditUserType.BROKER)
        .action(action)
        .targetType(TARGET_TYPE)
        .targetId(targetId)
        .after(after)
        .source(AuditSource.BROKER_UI)
        .build());
  }
}
