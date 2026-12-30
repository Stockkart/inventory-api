package com.inventory.product.service.vertical;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.rest.dto.request.UpdatePurchaseStatusRequest;
import com.inventory.product.service.CheckoutService;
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
 * refunds, only orders already sent to the kitchen, so on the bill; a rejected order's money goes back to the guest) and is derived on read, so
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

  /** The table's shared bill: orders billed on their own keep their money with their own bill. */
  public Legs forGroup(String groupId) {
    return of(shared(orders.findByGroupId(groupId)));
  }

  /** The money prepaid towards this bill, whether it is one order's own or the table's. */
  public Legs forBill(Purchase bill) {
    if (bill.getCafeTableOrderId() != null) {
      return of(ownOrder(bill));
    }
    List<CafeTableOrder> list = orders.findByGroupId(bill.getCafeTableGroupId());
    List<CafeTableOrder> settled =
        list.stream().filter(o -> bill.getId() != null && bill.getId().equals(o.getSettledBillId())).toList();
    return of(settled.isEmpty() ? shared(list) : settled);
  }

  private List<CafeTableOrder> ownOrder(Purchase bill) {
    return orders.findById(bill.getCafeTableOrderId()).map(List::of).orElse(List.of());
  }

  /** Without the orders of a shared bill the session has already paid. */
  static List<CafeTableOrder> shared(List<CafeTableOrder> list) {
    return list.stream().filter(o -> !o.isPaidInFull() && o.getSettledBillId() == null).toList();
  }

  /** One read for all the sessions. */
  public Map<String, Legs> forGroups(Collection<String> groupIds) {
    Map<String, List<CafeTableOrder>> byGroup = new HashMap<>();
    if (!groupIds.isEmpty()) {
      orders.findByGroupIdIn(groupIds).forEach(o -> byGroup.computeIfAbsent(o.getGroupId(), k -> new ArrayList<>()).add(o));
    }
    Map<String, Legs> out = new HashMap<>();
    groupIds.forEach(id -> out.put(id, of(shared(byGroup.getOrDefault(id, List.of())))));
    return out;
  }

  static Legs of(List<CafeTableOrder> list) {
    BigDecimal cash = BigDecimal.ZERO;
    BigDecimal online = BigDecimal.ZERO;
    for (CafeTableOrder o : list) {
      // Only orders on the bill: a paid order not yet sent is not part of what settlement charges.
      if (o.getStatus() != CafeTableOrderStatus.SENT) {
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

  /** What the counter still collects: the bill minus the prepaid money, never negative. */
  public static BigDecimal toCollect(BigDecimal total, BigDecimal prepaid) {
    return nz(total).subtract(nz(prepaid)).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
  }

  /** What goes back to the guest when they prepaid more than the bill, never negative. */
  public static BigDecimal toReturn(BigDecimal total, BigDecimal prepaid) {
    return nz(prepaid).subtract(nz(total)).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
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
    List<CafeTableOrder> list =
        bill.getCafeTableOrderId() == null ? shared(orders.findByGroupId(bill.getCafeTableGroupId())) : ownOrder(bill);
    long unsent =
        list.stream()
            .filter(o -> o.getStatus() != CafeTableOrderStatus.SENT && o.getStatus() != CafeTableOrderStatus.REJECTED)
            .filter(o -> CafeQrOrderService.paidOf(o).signum() > 0)
            .count();
    if (unsent > 0) {
      throw new ValidationException(
          unsent + " paid order(s) not yet sent to the kitchen. Send or refund them before settling.");
    }
    Legs prepaid = of(list);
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
      // The same defaults Sell applies to the method (credit + cash, cash + online, ...).
      CheckoutService.DefaultLegs d = CheckoutService.defaultLegs(total.subtract(prepaid.total()).max(BigDecimal.ZERO), request);
      cash = d.cash();
      online = d.online();
      credit = d.credit();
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
