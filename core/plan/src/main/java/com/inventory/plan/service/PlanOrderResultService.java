package com.inventory.plan.service;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.plan.domain.model.OrderPhase;
import com.inventory.plan.domain.model.OrderResult;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.mapper.PlanTransactionMapper;
import com.inventory.plan.rest.dto.response.PlanOrderResultResponse;
import com.inventory.plan.utils.PlanGstUtils;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.validation.PlanValidator;
import java.math.BigDecimal;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** What the payment result page shows for one of the shop's plan orders. Read-only. */
@Service
public class PlanOrderResultService {

  @Autowired
  private PlanPaymentOrderRepository planPaymentOrderRepository;

  @Autowired
  private PlanTransactionRepository planTransactionRepository;

  @Autowired
  private PlanTransactionMapper planTransactionMapper;

  @Autowired
  private PlanValidator planValidator;

  /** Show the taxable value and GST inside the total. A wrapper, so an empty env value reads as off. */
  @Value("${plan.show-gst-split:false}")
  Boolean showGstSplit = false;

  @Value("${plan.gst-rate-percent:18}")
  BigDecimal gstRatePercent = new BigDecimal("18");

  public PlanOrderResultResponse getResult(String shopId, String orderId) {
    planValidator.validateCancelOrder(shopId, orderId);
    PlanPaymentOrder order = planPaymentOrderRepository.findByIdAndShopId(orderId, shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Plan payment order", "id", orderId));
    OrderResult result = OrderResult.of(order.getStatus());

    PlanOrderResultResponse.PlanOrderResultResponseBuilder response = PlanOrderResultResponse.builder()
        .orderId(order.getId())
        .status(order.getStatus())
        .phase(OrderPhase.of(order.getStatus()))
        .result(result)
        .message(message(result, order.getStatus()))
        .polling(OrderResult.polls(order.getStatus()))
        .provider(order.getProvider())
        .transactionId(order.getProviderPaymentId())
        .paymentMethod(order.getPaymentMethod())
        .createdAt(order.getCreatedAt())
        .paidAt(order.getPaidAt())
        .planName(order.getPlanName())
        .addOnOnly(order.isAddOnOnly())
        .durationMonths(order.getDurationMonths())
        .items(order.getItems() != null ? planTransactionMapper.toLineResponses(order.getItems()) : null)
        .subtotal(order.getSubtotal())
        .discountTotal(order.getDiscountTotal())
        .walletCredit(order.getWalletCredit())
        .upgradeCredit(order.getUpgradeCredit())
        .upgradeFromPlanName(order.getUpgradeFromPlanName())
        .amount(order.getAmount())
        .currency(order.getCurrency())
        .validTill(validTill(order))
        .retryPlanId(retryPlanId(result, order))
        .refundedAmount(order.getRefundedAmount())
        .refundedAt(order.getRefundedAt());

    if (Boolean.TRUE.equals(showGstSplit)) {
      gstSplit(order, response);
    }
    return response.build();
  }

  private static String message(OrderResult result, String status) {
    return switch (result) {
      case SUCCESS -> PlanPaymentConstants.RESULT_MESSAGE_SUCCESS;
      case PENDING -> PlanPaymentConstants.RESULT_MESSAGE_PENDING;
      case PROCESSING -> PlanPaymentConstants.STATUS_FULFILMENT_FAILED.equals(status)
          ? PlanPaymentConstants.RESULT_MESSAGE_NEEDS_SUPPORT
          : PlanPaymentConstants.RESULT_MESSAGE_PROCESSING;
      case FAILED -> PlanPaymentConstants.RESULT_MESSAGE_FAILED;
      case EXPIRED -> PlanPaymentConstants.RESULT_MESSAGE_EXPIRED;
      case REFUNDED -> PlanPaymentConstants.RESULT_MESSAGE_REFUNDED;
    };
  }

  /** The granted term's end (from the grant record, not the live shop plan), else an add-on order's own. */
  private Instant validTill(PlanPaymentOrder order) {
    return planTransactionRepository.findFirstByPaymentOrderId(order.getId())
        .map(PlanTransaction::getTermEndsAt)
        .orElse(order.getTermEndsAt());
  }

  private static String retryPlanId(OrderResult result, PlanPaymentOrder order) {
    boolean ended = result == OrderResult.FAILED || result == OrderResult.EXPIRED;
    return ended && !order.isAddOnOnly() ? order.getPlanId() : null;
  }

  /** The split stored on the order; orders from before it was stored are split at the configured rate. */
  private void gstSplit(PlanPaymentOrder order, PlanOrderResultResponse.PlanOrderResultResponseBuilder response) {
    if (order.getGstAmount() != null && order.getTaxableAmount() != null) {
      response.taxableAmount(order.getTaxableAmount())
          .gstAmount(order.getGstAmount())
          .gstRatePercent(order.getGstRatePercent() != null ? order.getGstRatePercent() : gstRatePercent);
      return;
    }
    PlanGstUtils.GstSplit split = PlanGstUtils.splitInclusive(order.getAmount(), gstRatePercent);
    response.taxableAmount(split.taxable()).gstAmount(split.gst()).gstRatePercent(gstRatePercent);
  }
}
