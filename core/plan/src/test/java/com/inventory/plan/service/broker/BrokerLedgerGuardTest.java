package com.inventory.plan.service.broker;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import com.inventory.plan.domain.model.BrokerLedgerGuardDoc;
import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class BrokerLedgerGuardTest {

  @Mock private MongoTemplate mongoTemplate;
  @InjectMocks private BrokerLedgerGuard guard;

  @Test
  void lockOrderIncrementsTheOrdersGuardDocument() {
    guard.lockOrder("o1");

    ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> u = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).upsert(q.capture(), u.capture(), eq(BrokerLedgerGuardDoc.class));
    assertThat(q.getValue().getQueryObject().get("_id")).isEqualTo("order:o1");
    assertThat(u.getValue().getUpdateObject().toJson()).contains("$inc").contains("version");
  }

  @Test
  void lockBrokersWritesEachBrokerOnceInSortedOrder() {
    guard.lockBrokers(List.of("c", "a", "c", "b"));

    ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate, times(3)).upsert(q.capture(), any(Update.class), eq(BrokerLedgerGuardDoc.class));
    assertThat(q.getAllValues()).extracting(x -> x.getQueryObject().get("_id"))
        .containsExactly("broker:a", "broker:b", "broker:c");
  }

  @Test
  void noBrokersWritesNothing() {
    guard.lockBrokers(List.of());
    verify(mongoTemplate, never()).upsert(any(Query.class), any(Update.class), any(Class.class));
  }

  @Test
  void aDuplicateKeyOnTheFirstUpsertIsRetriedOnceAndTheSecondSucceeds() {
    when(mongoTemplate.upsert(any(Query.class), any(Update.class), eq(BrokerLedgerGuardDoc.class)))
        .thenThrow(new DuplicateKeyException("E11000"))
        .thenReturn(null);

    guard.lockOrder("o1");

    verify(mongoTemplate, times(2)).upsert(any(Query.class), any(Update.class), eq(BrokerLedgerGuardDoc.class));
  }

  @Test
  void aSecondDuplicateKeyPropagates() {
    when(mongoTemplate.upsert(any(Query.class), any(Update.class), eq(BrokerLedgerGuardDoc.class)))
        .thenThrow(new DuplicateKeyException("E11000"));

    assertThatThrownBy(() -> guard.lockOrder("o1")).isInstanceOf(DuplicateKeyException.class);
    verify(mongoTemplate, times(2)).upsert(any(Query.class), any(Update.class), eq(BrokerLedgerGuardDoc.class));
  }
}
