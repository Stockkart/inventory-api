package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditService;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.api.SellRight;
import com.inventory.user.domain.model.BrokerRules;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerRulesRepository;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.rest.dto.request.BrokerMoveRequest;
import com.inventory.user.rest.dto.response.BrokerMovePreviewResponse;
import com.inventory.user.rest.dto.response.BrokerMovePreviewResponse.NarrowedRight;
import com.inventory.user.validation.BrokerRulesValidator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BrokerMoveServiceTest {

  @Mock private BrokerUserRepository brokerUserRepository;
  @Mock private BrokerRulesRepository rulesRepository;
  @Mock private BrokerRightsResolver rightsResolver;
  @Mock private BrokerRulesService rulesService;
  @Mock private AuditService auditService;
  @Mock private MongoTx mongoTx;
  @Spy private BrokerRulesValidator validator = new BrokerRulesValidator();
  @InjectMocks private BrokerMoveService service;

  private static final CommissionRule CUT = new CommissionRule(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN);

  // t -> a -> a1 -> a2 ; t -> s ; x (separate top-level)
  private final BrokerUser t = broker("t", null, BrokerStatus.APPROVED);
  private final BrokerUser a = broker("a", "t", BrokerStatus.APPROVED, "t");
  private final BrokerUser a1 = broker("a1", "a", BrokerStatus.APPROVED, "t", "a");
  private final BrokerUser a2 = broker("a2", "a1", BrokerStatus.APPROVED, "t", "a", "a1");
  private final BrokerUser s = broker("s", "t", BrokerStatus.APPROVED, "t");

  private static BrokerUser broker(String id, String parent, BrokerStatus status, String... ancestors) {
    return BrokerUser.builder().id(id).email(id + "@x.in").name(id).status(status).parentBrokerId(parent)
        .ancestorIds(new ArrayList<>(List.of(ancestors))).build();
  }

  private static BrokerRules rules(String id, SellRight... rights) {
    return BrokerRules.builder().brokerId(id).sellRights(List.of(rights)).build();
  }

  private static SellRight right(String plan, String max) {
    return new SellRight(plan, new BigDecimal(max));
  }

  @SuppressWarnings("unchecked")
  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(Instant.parse("2026-12-09T06:00:00Z"), ZoneOffset.UTC);
    for (BrokerUser b : List.of(t, a, a1, a2, s)) {
      when(brokerUserRepository.findById(b.getId())).thenReturn(Optional.of(b));
    }
    when(brokerUserRepository.findByAncestorIdsContaining("a")).thenReturn(List.of(a2, a1));
    when(brokerUserRepository.findByAncestorIdsContaining("t")).thenReturn(List.of(a, a1, a2, s));
    when(brokerUserRepository.save(any(BrokerUser.class))).thenAnswer(i -> i.getArgument(0));
    when(rulesRepository.findByBrokerIdIn(any())).thenReturn(List.of());
    when(rightsResolver.effective(any())).thenReturn(List.of(right("STARTER", "50.00")));
    when(mongoTx.run(anyString(), anyString(), any(Supplier.class))).thenAnswer(i -> ((Supplier<?>) i.getArgument(2)).get());
  }

  private BrokerMoveRequest under(String parent) {
    return BrokerMoveRequest.builder().newParentBrokerId(parent).commissionRule(CUT).reason("restructure").build();
  }

  @Test
  void movingUnderASiblingRewritesTheWholeBranchInOneBrokerMoveTransaction() {
    service.move("admin", "a", under("s"));

    verify(mongoTx).run(eq(MongoTx.BROKER_MOVE), eq("a"), any(Supplier.class));
    assertThat(a.getParentBrokerId()).isEqualTo("s");
    assertThat(a.getAncestorIds()).containsExactly("t", "s");
    assertThat(a1.getAncestorIds()).containsExactly("t", "s", "a");
    assertThat(a2.getAncestorIds()).containsExactly("t", "s", "a", "a1");
    assertThat(a1.getParentBrokerId()).isEqualTo("a");
    verify(rulesService).setCommissionRule(eq(Actor.admin("admin")), eq("a"), any(CommissionRule.class));
    verify(auditService).record(any());
  }

  @Test
  void movingUnderItselfItsChildOrItsGrandchildIsRefusedAndNothingIsSaved() {
    for (String target : List.of("a", "a1", "a2")) {
      assertThatThrownBy(() -> service.move("admin", "a", under(target)))
          .isInstanceOf(ValidationException.class)
          .hasMessage("A broker cannot be placed under itself or its own branch");
    }
    verify(brokerUserRepository, never()).save(any());
    verify(rulesService, never()).setCommissionRule(any(), any(), any());
  }

  @Test
  void movingUnderAPendingOrMissingParentIsRefused() {
    s.setStatus(BrokerStatus.PENDING);
    assertThatThrownBy(() -> service.move("admin", "a", under("s"))).hasMessage("The new parent must be an approved broker");
    assertThatThrownBy(() -> service.move("admin", "a", under("nope"))).hasMessage("The new parent must be an approved broker");
    verify(brokerUserRepository, never()).save(any());
  }

  @Test
  void becomingTopLevelNeedsAPoolRuleAndDropsTheCommissionRule() {
    assertThatThrownBy(() -> service.move("admin", "a", BrokerMoveRequest.builder().build()))
        .isInstanceOf(ValidationException.class);
    verify(brokerUserRepository, never()).save(any());

    PoolRule pool = new PoolRule(new BigDecimal("100"), new BigDecimal("10"), new BigDecimal("20"));
    service.move("admin", "a", BrokerMoveRequest.builder().poolRule(pool).build());

    assertThat(a.getParentBrokerId()).isNull();
    assertThat(a.getAncestorIds()).isEmpty();
    assertThat(a2.getAncestorIds()).containsExactly("a", "a1");
    verify(rulesService).clearCommissionRule(Actor.admin("admin"), a);
    verify(rulesService).setPoolRule(eq(Actor.admin("admin")), eq("a"), any(PoolRule.class));
  }

  @Test
  void movingUnderAParentNeedsACommissionRuleAndDropsThePoolRule() {
    assertThatThrownBy(() -> service.move("admin", "a", BrokerMoveRequest.builder().newParentBrokerId("s").build()))
        .isInstanceOf(ValidationException.class);
    service.move("admin", "a", under("s"));
    verify(rulesService).clearPoolRule(Actor.admin("admin"), a);
  }

  @Test
  void previewListsTheNarrowedRightsAndSavesNothingThenMoveAppliesThem() {
    // new parent s allows STARTER at 50; a has STARTER 80 + GROWTH 10; a1 has STARTER 40 (fits); a2 has GROWTH 5
    when(rulesRepository.findByBrokerIdIn(any())).thenReturn(List.of(
        rules("a", right("STARTER", "80.00"), right("GROWTH", "10.00")),
        rules("a1", right("STARTER", "40.00")), rules("a2", right("GROWTH", "5.00"))));

    BrokerMovePreviewResponse preview = service.preview("a", under("s"));

    assertThat(preview.narrowedRights()).containsExactlyInAnyOrder(
        new NarrowedRight("a", "STARTER", new BigDecimal("80.00"), new BigDecimal("50.00"), false),
        new NarrowedRight("a", "GROWTH", new BigDecimal("10.00"), null, true),
        new NarrowedRight("a2", "GROWTH", new BigDecimal("5.00"), null, true));
    verify(brokerUserRepository, never()).save(any());
    verify(mongoTx, never()).run(anyString(), anyString(), any(Supplier.class));

    service.move("admin", "a", under("s"));
    ArgumentCaptor<List<SellRight>> cut = ArgumentCaptor.forClass(List.class);
    verify(rulesService).cutSellRights(eq(Actor.admin("admin")), eq(a), cut.capture());
    assertThat(cut.getValue()).containsExactly(right("STARTER", "50.00"));
    verify(rulesService).cutSellRights(eq(Actor.admin("admin")), eq(a2), eq(List.of()));
    verify(rulesService, never()).cutSellRights(any(), eq(a1), any());
  }

  @Test
  void aFailureMidwayPropagatesFromInsideTheTransactionFunction() {
    when(brokerUserRepository.save(any(BrokerUser.class)))
        .thenAnswer(i -> i.getArgument(0))
        .thenAnswer(i -> i.getArgument(0))
        .thenThrow(new IllegalStateException("db down"));

    assertThatThrownBy(() -> service.move("admin", "a", under("s"))).isInstanceOf(IllegalStateException.class);

    verify(mongoTx).run(eq(MongoTx.BROKER_MOVE), eq("a"), any(Supplier.class));
    verify(auditService, never()).record(any());
    verify(rulesService, never()).setCommissionRule(any(), any(), any());
  }
}
