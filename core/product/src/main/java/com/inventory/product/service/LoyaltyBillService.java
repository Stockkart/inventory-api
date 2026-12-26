package com.inventory.product.service;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.loyalty.api.LoyaltyPoints;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.rest.dto.response.BillLoyaltyResponse;
import com.inventory.user.api.CustomerDirectory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** Loyalty on a bill: who is matched to it, what it earns and what a return takes back. */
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
  public BillLoyaltyResponse attach(String shopId, String purchaseId, String email) {
    if (!StringUtils.hasText(email)) {
      throw new ValidationException("Enter the customer's email");
    }
    Purchase bill = purchases.findById(purchaseId)
        .filter(p -> Objects.equals(shopId, p.getShopId()))
        .orElseThrow(() -> new ResourceNotFoundException("Purchase", "id",
            "No purchase found with ID " + purchaseId));
    if (bill.getStatus() == PurchaseStatus.COMPLETED) {
      throw new ValidationException("This bill is already completed");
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
    save(shopId, bill, before);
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
    bill.setLoyaltyPointsEarned(loyalty.earn(shopId, memberId, bill.getId(), goodsAmount(bill)));
    bill.setLoyaltyBalance(loyalty.balance(shopId, memberId));
    save(shopId, bill, before);
  }

  public void takeBack(String shopId, Purchase bill, String refundId, BigDecimal returnedAmount,
      boolean fullyReturned) {
    if (bill.getLoyaltyPointsEarned() != null && bill.getLoyaltyPointsEarned() > 0) {
      loyalty.takeBack(shopId, bill.getId(), refundId, returnedAmount, fullyReturned);
    }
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

  private void save(String shopId, Purchase bill, Document before) {
    if (writer.writeChangedFields(shopId, bill, before) == 0) {
      throw new ValidationException("This bill changed just now. Reload it and try again.");
    }
  }
}
