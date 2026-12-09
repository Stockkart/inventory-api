package com.inventory.plan.service.broker;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import com.inventory.plan.domain.model.BrokerRowStatus;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import com.inventory.plan.mapper.BrokerLedgerMapper;
import com.inventory.plan.rest.dto.response.BrokerBalanceResponse;
import com.inventory.plan.rest.dto.response.BrokerEarningResponse;
import com.inventory.plan.rest.dto.response.BrokerLedgerRowResponse;
import com.inventory.plan.rest.dto.response.BrokerReviewResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** What the broker and admin ledger endpoints return. Reads only. */
@Service
public class BrokerLedgerQueryService {

  static final int MAX_PAGE_SIZE = 100;

  @Autowired
  private BrokerBalanceService balanceService;
  @Autowired
  private BrokerLedgerRepository ledger;
  @Autowired
  private BrokerLedgerMapper mapper;

  public BrokerBalanceResponse balance(String brokerId) {
    return mapper.toResponse(balanceService.balance(brokerId));
  }

  public List<BrokerEarningResponse> earnings(String brokerId, int page, int size) {
    int bounded = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    return balanceService.earnings(brokerId, page, bounded).stream().map(mapper::toResponse).toList();
  }

  /** Every row of a broker and/or an order, oldest first. At least one filter is needed. */
  public List<BrokerLedgerRowResponse> ledger(String brokerId, String orderId) {
    boolean byBroker = StringUtils.hasText(brokerId);
    boolean byOrder = StringUtils.hasText(orderId);
    if (!byBroker && !byOrder) {
      throw new ValidationException("Give a brokerId or an orderId");
    }
    List<BrokerLedgerRow> rows = byOrder ? ledger.findByOrderId(orderId.trim()) : ledger.findByBrokerId(brokerId.trim());
    return rows.stream()
        .filter(r -> !byBroker || brokerId.trim().equals(r.getBrokerId()))
        .sorted(Comparator.comparing(BrokerLedgerRow::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())))
        .map(mapper::toResponse).toList();
  }

  /** Self-sales still waiting for an admin, oldest first, one entry per order. */
  public List<BrokerReviewResponse> heldReviews() {
    List<BrokerLedgerRow> held = ledger.findByKindAndState(BrokerRowKind.SALE, BrokerRowState.HELD_REVIEW);
    if (held.isEmpty()) {
      return List.of();
    }
    Map<String, List<BrokerLedgerRow>> followUps = new HashMap<>();
    ledger.findByRefRowIdIn(held.stream().map(BrokerLedgerRow::getId).toList())
        .forEach(f -> followUps.computeIfAbsent(f.getRefRowId(), k -> new ArrayList<>()).add(f));
    Map<String, List<BrokerLedgerRow>> byOrder = new LinkedHashMap<>();
    held.stream()
        .filter(r -> BrokerBalanceService.statusOf(r, followUps.getOrDefault(r.getId(), List.of()))
            == BrokerRowStatus.HELD_REVIEW)
        .forEach(r -> byOrder.computeIfAbsent(r.getOrderId(), k -> new ArrayList<>()).add(r));
    return byOrder.values().stream().map(rows -> BrokerReviewResponse.builder()
            .orderId(rows.get(0).getOrderId()).shopId(rows.get(0).getShopId())
            .createdAt(rows.stream().map(BrokerLedgerRow::getCreatedAt).filter(Objects::nonNull)
                .min(Comparator.<Instant>naturalOrder()).orElse(null))
            .totalAmount(rows.stream().map(BrokerLedgerRow::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add))
            .rows(rows.stream().map(mapper::toResponse).toList()).build())
        .sorted(Comparator.comparing(BrokerReviewResponse::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())))
        .toList();
  }
}
