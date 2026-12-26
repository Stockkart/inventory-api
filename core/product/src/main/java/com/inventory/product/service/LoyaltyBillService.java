package com.inventory.product.service;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.loyalty.api.LoyaltyPoints;
import com.inventory.product.domain.model.DocumentTypes;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.rest.dto.response.BillLoyaltyResponse;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** Loyalty on a bill: who is matched to it, what it earns and what a return takes back. */
@Slf4j
@Service
public class LoyaltyBillService {

  @Autowired
  private LoyaltyPoints loyalty;

  @Autowired
  private PurchaseRepository purchases;

  @Autowired
  private PurchaseTargetedWriter writer;

  @Autowired
  private CustomerDirectory customers;

  /** Matches the bill's customer and the email given; anything but a match takes the member off. */
  public BillLoyaltyResponse attach(String shopId, String userId, String purchaseId, String email) {
    if (!StringUtils.hasText(email)) {
      throw new ValidationException("Enter the customer's email");
    }
    Purchase bill = purchases.findById(purchaseId)
        .filter(p -> Objects.equals(shopId, p.getShopId()) && DocumentTypes.isOpenToUser(p, userId))
        .orElseThrow(() -> new ResourceNotFoundException("Purchase", "id",
            "No purchase found with ID " + purchaseId));
    if (DocumentTypes.isEstimate(bill)
        || (bill.getStatus() != PurchaseStatus.CREATED && bill.getStatus() != PurchaseStatus.PENDING)) {
      throw new ValidationException("Points can only be used on an open bill");
    }
    String phone = StringUtils.hasText(bill.getCustomerId())
        ? customers.phoneOf(bill.getCustomerId()).orElse(null)
        : null;
    LoyaltyPoints.Match match = StringUtils.hasText(phone)
        ? loyalty.match(shopId, phone, email)
        : new LoyaltyPoints.Match(LoyaltyPoints.Status.NOT_MEMBER, null);

    Document before = writer.snapshot(bill);
    boolean matched = match.status() == LoyaltyPoints.Status.MATCHED;
    bill.setLoyaltyMemberId(matched ? match.memberId() : null);
    bill.setLoyaltyCustomerId(matched ? bill.getCustomerId() : null);
    bill.setLoyaltyMatchedBy(matched ? userId : null);
    if (writer.writeChangedFields(shopId, bill, before) == 0) {
      throw new ValidationException("This bill changed just now. Reload it and try again.");
    }
    return new BillLoyaltyResponse(match.status().name(),
        matched ? loyalty.balance(shopId, match.memberId()) : null);
  }

  /** Runs inside the completion's transaction, after the bill itself is written. */
  public void earn(String shopId, Purchase bill) {
    String memberId = bill.getLoyaltyMemberId();
    // a customer changed after the match is someone else's bill
    if (memberId == null || !Objects.equals(bill.getLoyaltyCustomerId(), bill.getCustomerId())) {
      return;
    }
    Document before = writer.snapshot(bill);
    try {
      int earned = loyalty.earn(shopId, memberId, bill.getId(), goodsAmount(bill), bill.getLoyaltyMatchedBy());
      bill.setLoyaltyBalance(loyalty.balance(shopId, memberId));
      bill.setLoyaltyPointsEarned(earned);
    } catch (DataAccessException e) {
      // the database: the transaction is already lost, and MongoTx runs the completion again
      throw e;
    } catch (RuntimeException e) {
      log.error("Loyalty could not earn on bill {} of shop {}", bill.getId(), shopId, e);
      return;
    }
    // the bill is already settled here, so a refused write costs only the figures shown on it
    if (writer.writeChangedFields(shopId, bill, before) == 0) {
      log.error("Loyalty points of bill {} of shop {} were not stored on the bill", bill.getId(), shopId);
    }
  }

  /** The ledger knows whether the bill earned; the figure stored on the bill is only for display. */
  public void takeBack(String shopId, Purchase bill, String refundId, BigDecimal returnedAmount,
      boolean fullyReturned, String userId) {
    loyalty.takeBack(shopId, bill.getId(), refundId, returnedAmount, fullyReturned, userId);
  }

  /** What the customer pays for the goods, GST included: no delivery or other charges. */
  static BigDecimal goodsAmount(Purchase bill) {
    return nz(bill.getSubTotal())
        .add(nz(bill.getTaxTotal()))
        .subtract(nz(bill.getChargesTax()))
        .subtract(nz(bill.getSaleAdditionalDiscountTotal()))
        // as the bill itself is rounded to the rupee
        .setScale(0, RoundingMode.HALF_UP);
  }

  private static BigDecimal nz(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }
}
