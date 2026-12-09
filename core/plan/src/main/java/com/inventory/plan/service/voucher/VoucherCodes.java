package com.inventory.plan.service.voucher;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.AddOnVoucher;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.service.EffectivePlanResolver;
import com.inventory.plan.utils.PlanVoucherPricing;
import java.math.BigDecimal;
import java.security.SecureRandom;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;

/** Voucher code generation and the "plan can take a voucher" check, shared by admin and broker voucher creation. */
@Slf4j
final class VoucherCodes {

  /** No 0/O or 1/I, so codes survive being read out over the phone. */
  private static final char[] ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
  /** 31^10 codes per prefix, so guessing one is impractical even before the lookup limiter. */
  static final int RANDOM_LENGTH = 10;
  private static final int MAX_CODE_ATTEMPTS = 5;
  private static final SecureRandom RANDOM = new SecureRandom();

  private VoucherCodes() {
  }

  static AddOnVoucher insertWithGeneratedCode(MongoTemplate mongoTemplate, AddOnVoucher voucher, String prefix) {
    for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
      voucher.setId(null);
      voucher.setCode(prefix + "-" + randomPart());
      try {
        return mongoTemplate.insert(voucher);
      } catch (DuplicateKeyException e) {
        log.debug("Generated voucher code {} already exists; retrying", voucher.getCode());
      }
    }
    throw new BaseException(ErrorCode.DUPLICATE_RESOURCE,
        "Could not generate a unique voucher code after " + MAX_CODE_ATTEMPTS + " attempts; try again");
  }

  static Plan requireSellablePlan(PlanRepository planRepository, String planCode) {
    Plan plan = planRepository.findByCode(planCode)
        .orElseThrow(() -> new ResourceNotFoundException("Plan", "code", planCode));
    if (!EffectivePlanResolver.isActive(plan)) {
      throw new ValidationException("Plan " + planCode + " is hidden; show it before issuing vouchers");
    }
    BigDecimal price = PlanVoucherPricing.planPrice(plan);
    if (price == null || price.signum() <= 0) {
      throw new ValidationException("Plan " + planCode + " has no sale price, so it cannot take a voucher");
    }
    return plan;
  }

  private static String randomPart() {
    char[] chars = new char[RANDOM_LENGTH];
    for (int i = 0; i < RANDOM_LENGTH; i++) {
      chars[i] = ALPHABET[RANDOM.nextInt(ALPHABET.length)];
    }
    return new String(chars);
  }
}
