package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.rest.dto.response.CafeTableBoardResponse;
import com.inventory.product.rest.dto.response.CafeTableBoardResponse.Table;
import com.inventory.product.service.vertical.CafeTableOccupancy.Session;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * The Dine In grid. Every open screen polls it, so the number of reads is fixed: nothing here reads
 * per table, session or order. Pricing an order reads nothing.
 */
@Service
public class CafeTableBoard {

  private final CafeTableRepository tables;
  private final CafeQrSettingsRepository settings;
  private final CafeTableOrderRepository orders;
  private final CafeTableOccupancy occupancy;
  private final CafeQrOrderService orderService;

  public CafeTableBoard(
      CafeTableRepository tables,
      CafeQrSettingsRepository settings,
      CafeTableOrderRepository orders,
      CafeTableOccupancy occupancy,
      CafeQrOrderService orderService) {
    this.tables = tables;
    this.settings = settings;
    this.orders = orders;
    this.occupancy = occupancy;
    this.orderService = orderService;
  }

  public CafeTableBoardResponse board(String shopId) {
    CafeTableService.requireShop(shopId);
    Map<String, List<Session>> holding = occupancy.holdingByTable(shopId);
    List<String> groupIds =
        holding.values().stream().flatMap(Collection::stream).map(s -> s.group().getId()).toList();
    // Again, in full: occupancy reads recent orders only, and an older bill's prepaid money counts too.
    Map<String, List<CafeTableOrder>> byGroup =
        groupIds.isEmpty()
            ? Map.of()
            : orders.findByGroupIdIn(groupIds).stream()
                .collect(Collectors.groupingBy(CafeTableOrder::getGroupId));
    Instant now = Instant.now();
    return new CafeTableBoardResponse(
        settings.findById(shopId).map(CafeQrSettings::allowsMultipleCustomers).orElse(true),
        tables.findByShopIdOrderBySortOrderAscNameKeyAsc(shopId).stream()
            .filter(t -> t.isActive() || holding.containsKey(t.getId()))
            .map(
                t ->
                    new Table(
                        t.getId(),
                        t.getName(),
                        t.isActive(),
                        t.getColor(),
                        holding.getOrDefault(t.getId(), List.of()).stream()
                            .map(s -> toResponse(s, byGroup.getOrDefault(s.group().getId(), List.of()), now))
                            .toList()))
            .toList());
  }

  private CafeTableBoardResponse.Session toResponse(Session s, List<CafeTableOrder> list, Instant now) {
    Purchase bill = s.bill();
    List<CafeTableOrder> waiting = list.stream().filter(o -> CafeTableOccupancy.isWaiting(o, now)).toList();
    int stalled = (int) list.stream().filter(o -> CafeTableOccupancy.isStalled(o, now)).count();
    BigDecimal prepaid = CafeTablePrepaid.of(CafeTablePrepaid.shared(list)).total();
    BigDecimal due = CafeTablePrepaid.toCollect(bill == null ? null : bill.getGrandTotal(), prepaid);
    BigDecimal back =
        bill == null ? BigDecimal.ZERO : CafeTablePrepaid.toReturn(bill.getGrandTotal(), prepaid);
    for (CafeTableOrder o : waiting) {
      due = due.add(CafeTablePrepaid.toCollect(orderService.amountOf(o), CafeQrOrderService.paidOf(o)));
    }
    BigDecimal paid =
        list.stream()
            .filter(o -> o.getStatus() != CafeTableOrderStatus.REJECTED)
            .map(CafeQrOrderService::paidOf)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    return new CafeTableBoardResponse.Session(
        s.group().getId(),
        bill == null ? null : bill.getId(),
        bill == null ? null : bill.getStatus().name(),
        customerName(s.group(), bill),
        s.group().getCaptainName(),
        s.group().getCreatedAt(),
        due,
        paid,
        back,
        waiting.size(),
        stalled,
        waiting.isEmpty() && stalled == 0 && (bill == null || !CafeTableOccupancy.hasItems(bill)));
  }

  static String customerName(CafeTableGroup group, Purchase bill) {
    // A name saved on a bill with a customer account outranks the name the session opened with. A
    // General Customer bill has an account too, so a name the cashier types also wins.
    if (bill != null && StringUtils.hasText(bill.getCustomerId()) && StringUtils.hasText(bill.getCustomerName())) {
      return bill.getCustomerName();
    }
    if (StringUtils.hasText(group.getCustomerName())) {
      return group.getCustomerName();
    }
    return bill != null && StringUtils.hasText(bill.getCustomerName()) ? bill.getCustomerName() : null;
  }
}
