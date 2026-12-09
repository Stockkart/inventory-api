package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import com.inventory.plan.mapper.BrokerLedgerMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerLedgerQueryServiceTest {

  @Mock private BrokerLedgerRepository ledger;
  @Mock private BrokerBalanceService balanceService;
  @Spy private BrokerLedgerMapper mapper = Mappers.getMapper(BrokerLedgerMapper.class);
  @InjectMocks private BrokerLedgerQueryService service;

  private static BrokerLedgerRow held(String id, String order, String amount, long at) {
    return BrokerLedgerRow.builder().id(id).orderId(order).shopId("s").brokerId("b").part(BrokerPart.MARGIN)
        .kind(BrokerRowKind.SALE).state(BrokerRowState.HELD_REVIEW).amount(new BigDecimal(amount))
        .createdAt(Instant.ofEpochSecond(at)).build();
  }

  @Test
  void theAdminLedgerNeedsAFilter() {
    assertThatThrownBy(() -> service.ledger(" ", null)).isInstanceOf(ValidationException.class);
  }

  @Test
  void heldReviewsGroupByOrderAndDropDecidedOnes() {
    when(ledger.findByKindAndState(BrokerRowKind.SALE, BrokerRowState.HELD_REVIEW)).thenReturn(List.of(
        held("a", "o1", "10.00", 1), held("b", "o1", "5.00", 1), held("c", "o2", "7.00", 2)));
    when(ledger.findByRefRowIdIn(List.of("a", "b", "c"))).thenReturn(List.of(
        BrokerLedgerRow.builder().refRowId("c").kind(BrokerRowKind.FORFEITED).step(BrokerLedgerRow.STEP_REVIEW).build()));

    var reviews = service.heldReviews();

    assertThat(reviews).hasSize(1);
    assertThat(reviews.get(0).getOrderId()).isEqualTo("o1");
    assertThat(reviews.get(0).getTotalAmount()).isEqualByComparingTo("15.00");
    assertThat(reviews.get(0).getRows()).hasSize(2);
  }
}
