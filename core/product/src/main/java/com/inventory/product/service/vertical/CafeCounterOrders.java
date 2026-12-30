package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeKotPunch;
import com.inventory.product.domain.model.CafeKotPunchDelta;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Lists what the counter punches on a table's bill next to the guests' own orders, as one sent
 * {@link CafeTableOrder} per press: Cooking, Delivered and who holds a table then read one record.
 * The food stays billed on the table's bill; this order carries no money.
 */
@Service
public class CafeCounterOrders {

  private static final String GUEST_PRESS = "qr-";

  private final CafeTableOrderRepository orders;
  private final CafeTableGroupRepository groups;
  private final PurchaseRepository purchases;
  private final CafeQrOrderService orderService;

  public CafeCounterOrders(
      CafeTableOrderRepository orders,
      CafeTableGroupRepository groups,
      PurchaseRepository purchases,
      CafeQrOrderService orderService) {
    this.orders = orders;
    this.groups = groups;
    this.purchases = purchases;
    this.orderService = orderService;
  }

  /** Run after the punch, any number of times; a press that sent nothing left no punch to list. */
  public void record(String shopId, String purchaseId, String idempotencyKey) {
    Purchase bill = purchases.findById(purchaseId).filter(p -> shopId.equals(p.getShopId())).orElse(null);
    CafeKotPunch punch = bill == null ? null : punchOf(bill, idempotencyKey);
    if (punch == null || punch.getDeltas() == null) {
      return;
    }
    CafeTableGroup group = groups.findByIdAndShopId(bill.getCafeTableGroupId(), shopId).orElse(null);
    if (group == null) {
      return;
    }
    List<CafeTableOrder> session = orders.findByGroupId(group.getId());
    Map<String, Integer> guests = guestsOwn(session, idempotencyKey);
    List<PurchaseItem> sent = new ArrayList<>();
    Map<String, Integer> takenBack = new HashMap<>();
    for (CafeKotPunchDelta delta : punch.getDeltas()) {
      int quantity = delta.getQuantity() == null ? 0 : delta.getQuantity();
      if (quantity < 0) {
        takenBack.merge(delta.getSellableRef(), -quantity, Integer::sum);
        continue;
      }
      int theirs = Math.min(quantity, guests.getOrDefault(delta.getSellableRef(), 0));
      guests.computeIfPresent(delta.getSellableRef(), (ref, left) -> left - theirs);
      PurchaseItem line = lineOf(bill, delta);
      if (quantity > theirs && line != null) {
        sent.add(portion(line, quantity - theirs));
      }
    }
    if (!takenBack.isEmpty()) {
      takeBack(session, takenBack, punch.getPunchId());
    }
    if (!sent.isEmpty()) {
      insert(bill, group, punch, sent);
    }
  }

  private void insert(Purchase bill, CafeTableGroup group, CafeKotPunch punch, List<PurchaseItem> items) {
    String key = "counter-" + punch.getPunchId();
    if (orders.findByShopIdAndIdempotencyKey(bill.getShopId(), key).isPresent()) {
      return;
    }
    Instant at = punch.getCreatedAt() == null ? Instant.now() : punch.getCreatedAt();
    CafeTableOrder order = new CafeTableOrder();
    order.setShopId(bill.getShopId());
    order.setTableId(group.getTableId());
    order.setTableName(bill.getTableLabel());
    order.setGroupId(group.getId());
    order.setOrderNo(orderService.nextOrderNo(bill.getShopId()));
    order.setCustomerName(CafeTableBoard.customerName(group, bill));
    order.setCustomerPhone(group.getCustomerPhone());
    order.setIdempotencyKey(key);
    order.setItems(items);
    order.setOrderType(punch.getOrderType());
    order.setStatus(CafeTableOrderStatus.SENT);
    order.setCounter(true);
    order.setTokenNo(bill.getTokenNo());
    order.setPurchaseId(bill.getId());
    order.setPunchId(punch.getPunchId());
    // The Sell screen prints the ticket itself, so any print from Cooking is a second one.
    order.setKotPrintedAt(at);
    order.setCreatedAt(at);
    order.setUpdatedAt(at);
    try {
      orders.insert(order);
    } catch (DuplicateKeyException replay) {
      // The same press, listed by another request a moment ago.
    }
  }

  /** Newest first, as the kitchen has done least on it. Delivered food stays listed as it was served. */
  private void takeBack(List<CafeTableOrder> session, Map<String, Integer> takenBack, String punchId) {
    if (session.stream().anyMatch(o -> o.getCancelPunchIds() != null && o.getCancelPunchIds().contains(punchId))) {
      return;
    }
    List<CafeTableOrder> cooking =
        session.stream()
            .filter(o -> o.isCounter() && o.getStatus() == CafeTableOrderStatus.SENT)
            .filter(o -> o.getDeliveredAt() == null)
            .sorted(Comparator.comparing(CafeTableOrder::getCreatedAt).reversed())
            .toList();
    for (CafeTableOrder order : cooking) {
      List<PurchaseItem> left = new ArrayList<>();
      boolean changed = false;
      for (PurchaseItem item : order.getItems()) {
        int had = item.getBaseQuantity();
        int less = Math.min(had, takenBack.getOrDefault(item.getSellableRef(), 0));
        if (less > 0) {
          takenBack.merge(item.getSellableRef(), -less, Integer::sum);
          changed = true;
        }
        if (had > less) {
          left.add(less == 0 ? item : portion(item, had - less));
        }
      }
      if (!changed) {
        continue;
      }
      if (left.isEmpty()) {
        order.setStatus(CafeTableOrderStatus.REJECTED);
        order.setRejectReason("Taken off the bill");
      } else {
        order.setItems(left);
      }
      if (order.getCancelPunchIds() == null) {
        order.setCancelPunchIds(new ArrayList<>());
      }
      order.getCancelPunchIds().add(punchId);
      order.setUpdatedAt(Instant.now());
      orders.save(order);
    }
  }

  private static CafeKotPunch punchOf(Purchase bill, String idempotencyKey) {
    return bill.getCafeKotPunches() == null
        ? null
        : bill.getCafeKotPunches().stream()
            .filter(p -> idempotencyKey.equals(p.getIdempotencyKey()))
            .findFirst()
            .orElse(null);
  }

  /** A guest order's press also sends what the counter had not sent yet; the guest's part is listed already. */
  private static Map<String, Integer> guestsOwn(List<CafeTableOrder> session, String idempotencyKey) {
    Map<String, Integer> own = new HashMap<>();
    if (idempotencyKey.startsWith(GUEST_PRESS)) {
      String punchId = idempotencyKey.substring(GUEST_PRESS.length());
      session.stream()
          .filter(o -> !o.isCounter() && punchId.equals(o.getPunchId()))
          .flatMap(o -> o.getItems().stream())
          .forEach(i -> own.merge(i.getSellableRef(), i.getBaseQuantity() == null ? 0 : i.getBaseQuantity(), Integer::sum));
    }
    return own;
  }

  /** The same dish can be on two lines; the note tells them apart as far as the kitchen is concerned. */
  private static PurchaseItem lineOf(Purchase bill, CafeKotPunchDelta delta) {
    List<PurchaseItem> same =
        bill.getItems() == null
            ? List.of()
            : bill.getItems().stream().filter(i -> Objects.equals(i.getSellableRef(), delta.getSellableRef())).toList();
    return same.stream()
        .filter(i -> Objects.equals(i.getNote(), delta.getNote()))
        .findFirst()
        .orElse(same.isEmpty() ? null : same.get(0));
  }

  private static PurchaseItem portion(PurchaseItem line, int baseQuantity) {
    PurchaseItem part = new PurchaseItem();
    BeanUtils.copyProperties(line, part);
    BigDecimal whole = line.getQuantity();
    if (whole != null && line.getBaseQuantity() != null && line.getBaseQuantity() != 0) {
      part.setQuantity(
          whole
              .multiply(BigDecimal.valueOf(baseQuantity))
              .divide(BigDecimal.valueOf(line.getBaseQuantity()), MathContext.DECIMAL64));
    }
    part.setBaseQuantity(baseQuantity);
    return part;
  }
}
