package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.rest.dto.request.UpdatePurchaseStatusRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Money a QR guest paid before the bill was settled. It lives on the orders (payments minus
 * refunds, rejected orders excluded: that money goes back to the guest) and is derived on read, so
 * the bill and the queue cannot disagree. It is booked only at settlement, as part of the bill's
 * ordinary cash / online split, so a guest who paid first is not charged again at the counter.
 */
@Component
public class CafeTablePrepaid {

  /** Prepaid money by leg: CASH goes to the cash leg, UPI / BANK / CARD to the online leg. */
  public record Legs(BigDecimal cash, BigDecimal online) {
    public BigDecimal total() {
      return cash.add(online);
    }
  }

  private static final Legs NONE = new Legs(BigDecimal.ZERO, BigDecimal.ZERO);

  private final CafeTableOrderRepository orders;

  public CafeTablePrepaid(CafeTableOrderRepository orders) {
    this.orders = orders;
  }

  public Legs forGroup(String groupId) {
    return of(orders.findByGroupId(groupId));
  }

  /** One read for all the sessions. */
  public Map<String, Legs> forGroups(Collection<String> groupIds) {
    Map<String, List<CafeTableOrder>> byGroup = new HashMap<>();
    if (!groupIds.isEmpty()) {
      orders.findByGroupIdIn(groupIds).forEach(o -> byGroup.computeIfAbsent(o.getGroupId(), k -> new ArrayList<>()).add(o));
    }
    Map<String, Legs> out = new HashMap<>();
    groupIds.forEach(id -> out.put(id, of(byGroup.getOrDefault(id, List.of()))));
    return out;
  }

  static Legs of(List<CafeTableOrder> list) {
    BigDecimal cash = BigDecimal.ZERO;
    BigDecimal online = BigDecimal.ZERO;
    for (CafeTableOrder o : list) {
      if (o.getStatus() == CafeTableOrderStatus.REJECTED) {
        continue;
      }
      for (CafeTableOrder.Payment p : o.getPayments()) {
        if ("CASH".equals(p.getMode())) {
          cash = cash.add(p.getAmount());
        } else {
          online = online.add(p.getAmount());
        }
      }
      for (CafeTableOrder.Refund r : o.getRefunds()) {
        if ("CASH".equals(r.getMode())) {
          cash = cash.subtract(r.getAmount());
        } else {
          online = online.subtract(r.getAmount());
        }
      }
    }
    return new Legs(cash.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP), online.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP));
  }

  public static Legs none() {
    return NONE;
  }

  /**
   * Turns what the counter collected into the bill's full split: the prepaid legs are added to the
   * request's own cash / online amounts. The request carries only what the counter took (the bill's
   * {@code balanceDue}); with no explicit split the whole balance goes in the chosen method's leg.
   * If the guest prepaid more than the bill came to, the excess is the money handed back and comes
   * off the cash leg first, so the legs never exceed the total.
   */
  public void foldIntoSettlement(Purchase bill, UpdatePurchaseStatusRequest request) {
    if (bill.getCafeTableGroupId() == null) {
      return;
    }
    Legs prepaid = forGroup(bill.getCafeTableGroupId());
    if (prepaid.total().signum() <= 0) {
      return;
    }
    BigDecimal total = bill.getGrandTotal() == null ? BigDecimal.ZERO : bill.getGrandTotal();
    BigDecimal cash;
    BigDecimal online;
    BigDecimal credit;
    if (request.getCashAmount() != null || request.getOnlineAmount() != null || request.getCreditAmount() != null) {
      cash = nz(request.getCashAmount());
      online = nz(request.getOnlineAmount());
      credit = nz(request.getCreditAmount());
    } else {
      BigDecimal due = total.subtract(prepaid.total()).max(BigDecimal.ZERO);
      String method = request.getPaymentMethod() == null ? "CASH" : request.getPaymentMethod().trim().toUpperCase();
      cash = BigDecimal.ZERO;
      online = BigDecimal.ZERO;
      credit = BigDecimal.ZERO;
      switch (method) {
        case "CREDIT" -> credit = due;
        case "ONLINE", "UPI", "BANK", "CARD" -> online = due;
        default -> cash = due;
      }
    }
    cash = cash.add(prepaid.cash());
    online = online.add(prepaid.online());
    BigDecimal excess = cash.add(online).add(credit).subtract(total).min(prepaid.total());
    if (excess.signum() > 0) {
      BigDecimal fromCash = excess.min(cash);
      cash = cash.subtract(fromCash);
      online = online.subtract(excess.subtract(fromCash));
    }
    request.setCashAmount(cash);
    request.setOnlineAmount(online);
    request.setCreditAmount(credit);
  }

  private static BigDecimal nz(BigDecimal v) {
    return v == null ? BigDecimal.ZERO : v;
  }
}
