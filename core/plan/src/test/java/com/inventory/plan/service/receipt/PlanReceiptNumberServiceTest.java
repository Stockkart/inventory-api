package com.inventory.plan.service.receipt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanReceiptSequence;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;

@ExtendWith(MockitoExtension.class)
class PlanReceiptNumberServiceTest {

  private static final Instant PAID_AT = Instant.parse("2026-12-03T19:11:00Z");

  @Mock private MongoTemplate mongoTemplate;
  @Mock private PlanPaymentOrderRepository orderRepository;

  @InjectMocks private PlanReceiptNumberService service;

  @Test
  void financialYearSwitchesOnFirstAprilIst() {
    assertThat(PlanReceiptNumberService.financialYear(Instant.parse("2027-03-31T18:29:59Z")))
        .isEqualTo("2026-27");
    assertThat(PlanReceiptNumberService.financialYear(Instant.parse("2027-03-31T18:30:00Z")))
        .isEqualTo("2027-28");
  }

  @Test
  void formatPadsToSixDigits() {
    assertThat(PlanReceiptNumberService.format("2026-27", 123)).isEqualTo("SKR/2026-27/000123");
  }

  @Test
  void keepsExistingNumber() {
    PlanPaymentOrder order = paidOrder();
    order.setReceiptNumber("SKR/2026-27/000005");

    assertThat(service.assignIfMissing(order)).isEqualTo("SKR/2026-27/000005");

    verifyNoInteractions(mongoTemplate);
  }

  @Test
  void assignsNextCounterValue() {
    PlanPaymentOrder order = paidOrder();
    when(mongoTemplate.findAndModify(any(Query.class), any(UpdateDefinition.class),
        any(FindAndModifyOptions.class), eq(PlanReceiptSequence.class)))
        .thenReturn(new PlanReceiptSequence("2026-27", 7));
    when(mongoTemplate.findAndModify(any(Query.class), any(UpdateDefinition.class),
        any(FindAndModifyOptions.class), eq(PlanPaymentOrder.class)))
        .thenReturn(order);

    assertThat(service.assignIfMissing(order)).isEqualTo("SKR/2026-27/000007");
    assertThat(order.getReceiptNumber()).isEqualTo("SKR/2026-27/000007");
  }

  @Test
  void counterIsIncrementedUpsertedAndReadBackNew() {
    PlanPaymentOrder order = paidOrder();
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<UpdateDefinition> update = ArgumentCaptor.forClass(UpdateDefinition.class);
    ArgumentCaptor<FindAndModifyOptions> options = ArgumentCaptor.forClass(FindAndModifyOptions.class);
    when(mongoTemplate.findAndModify(query.capture(), update.capture(), options.capture(),
        eq(PlanReceiptSequence.class))).thenReturn(new PlanReceiptSequence("2026-27", 7));
    when(mongoTemplate.findAndModify(any(Query.class), any(UpdateDefinition.class),
        any(FindAndModifyOptions.class), eq(PlanPaymentOrder.class))).thenReturn(order);

    service.assignIfMissing(order);

    assertThat(query.getValue().getQueryObject()).containsEntry("_id", "2026-27");
    assertThat(update.getValue().getUpdateObject().toString()).contains("$inc").contains("seq");
    assertThat(options.getValue().isUpsert()).isTrue();
    assertThat(options.getValue().isReturnNew()).isTrue();
  }

  @Test
  void numberIsStoredOnlyWhileTheOrderHasNone() {
    PlanPaymentOrder order = paidOrder();
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<UpdateDefinition> update = ArgumentCaptor.forClass(UpdateDefinition.class);
    when(mongoTemplate.findAndModify(any(Query.class), any(UpdateDefinition.class),
        any(FindAndModifyOptions.class), eq(PlanReceiptSequence.class)))
        .thenReturn(new PlanReceiptSequence("2026-27", 7));
    when(mongoTemplate.findAndModify(query.capture(), update.capture(), any(FindAndModifyOptions.class),
        eq(PlanPaymentOrder.class))).thenReturn(order);

    service.assignIfMissing(order);

    assertThat(query.getValue().getQueryObject())
        .containsEntry("_id", "order-1")
        .containsKey("receiptNumber")
        .containsEntry("receiptNumber", null);
    assertThat(update.getValue().getUpdateObject().toString())
        .contains("$set").contains("receiptNumber").contains("SKR/2026-27/000007");
  }

  @Test
  void aMissingCounterResultIsAnErrorNotSequenceOne() {
    PlanPaymentOrder order = paidOrder();
    when(mongoTemplate.findAndModify(any(Query.class), any(UpdateDefinition.class),
        any(FindAndModifyOptions.class), eq(PlanReceiptSequence.class))).thenReturn(null);

    assertThatThrownBy(() -> service.assignIfMissing(order)).isInstanceOf(IllegalStateException.class);
    verify(mongoTemplate, never()).findAndModify(any(Query.class), any(UpdateDefinition.class),
        any(FindAndModifyOptions.class), eq(PlanPaymentOrder.class));
  }

  @Test
  void lostRaceReturnsStoredNumber() {
    PlanPaymentOrder order = paidOrder();
    PlanPaymentOrder stored = paidOrder();
    stored.setReceiptNumber("SKR/2026-27/000006");
    when(mongoTemplate.findAndModify(any(Query.class), any(UpdateDefinition.class),
        any(FindAndModifyOptions.class), eq(PlanReceiptSequence.class)))
        .thenReturn(new PlanReceiptSequence("2026-27", 8));
    when(mongoTemplate.findAndModify(any(Query.class), any(UpdateDefinition.class),
        any(FindAndModifyOptions.class), eq(PlanPaymentOrder.class)))
        .thenReturn(null);
    when(orderRepository.findById("order-1")).thenReturn(Optional.of(stored));

    assertThat(service.assignIfMissing(order)).isEqualTo("SKR/2026-27/000006");
  }

  @Test
  void paidOrderWithoutPaidAtIsNotAvailable() {
    PlanPaymentOrder order = paidOrder();
    order.setPaidAt(null);

    assertThatThrownBy(() -> service.assignIfMissing(order))
        .isInstanceOfSatisfying(BaseException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RECEIPT_NOT_AVAILABLE));
    verify(mongoTemplate, never()).findAndModify(any(Query.class), any(UpdateDefinition.class),
        any(FindAndModifyOptions.class), eq(PlanReceiptSequence.class));
  }

  private static PlanPaymentOrder paidOrder() {
    PlanPaymentOrder order = new PlanPaymentOrder();
    order.setId("order-1");
    order.setShopId("shop-1");
    order.setPaidAt(PAID_AT);
    return order;
  }
}
