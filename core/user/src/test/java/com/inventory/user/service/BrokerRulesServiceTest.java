package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditService;
import com.inventory.common.exception.ValidationException;
import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.api.SellRight;
import com.inventory.user.api.port.BrokerPlanPort;
import com.inventory.user.domain.model.BrokerNotice;
import com.inventory.user.domain.model.BrokerRuleChange;
import com.inventory.user.domain.model.BrokerRules;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerNoticeRepository;
import com.inventory.user.domain.repository.BrokerRuleChangeRepository;
import com.inventory.user.domain.repository.BrokerRulesRepository;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.validation.BrokerRulesValidator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerRulesServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-09T06:00:00Z");

  @Mock
  private BrokerUserRepository brokerUserRepository;
  @Mock
  private BrokerRulesRepository rulesRepository;
  @Mock
  private BrokerNoticeRepository noticeRepository;
  @Mock
  private BrokerRuleChangeRepository changeRepository;
  @Mock
  private BrokerRightsResolver rightsResolver;
  @Mock
  private AuditService auditService;
  @Mock
  private Messaging messaging;
  @Mock
  private BrokerPlanPort brokerPlans;
  @Spy
  private BrokerRulesValidator validator = new BrokerRulesValidator();

  @InjectMocks
  private BrokerRulesService service;

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    lenient().when(messaging.canSend(EmailSender.BROKER)).thenReturn(true);
  }

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  private static BrokerUser broker(String id, String parent, String... ancestors) {
    return BrokerUser.builder().id(id).email(id + "@x.in").name(id).status(BrokerStatus.APPROVED)
        .parentBrokerId(parent).ancestorIds(List.of(ancestors)).build();
  }

  private void found(BrokerUser... brokers) {
    for (BrokerUser b : brokers) {
      when(brokerUserRepository.findById(b.getId())).thenReturn(Optional.of(b));
    }
  }

  @Test
  void adminSetsPoolRuleOnTopLevelAndItIsLoggedAndNotified() {
    found(broker("t", null));
    when(rulesRepository.findByBrokerId("t")).thenReturn(Optional.empty());
    when(rulesRepository.save(any(BrokerRules.class))).thenAnswer(i -> i.getArgument(0));

    BrokerRules saved = service.setPoolRule(Actor.admin("a1"), "t",
        new PoolRule(d("100"), d("10"), d("20")));

    assertThat(saved.getPoolRule()).isEqualTo(new PoolRule(d("100.00"), d("10.00"), d("20.00")));
    verify(changeRepository, times(1)).save(any(BrokerRuleChange.class));
    verify(noticeRepository, times(1)).save(any(BrokerNotice.class));
    verify(messaging).sendEmail(eq(EmailSender.BROKER), anyString(), anyString(), anyString(), anyMap());
  }

  private void changePool() {
    found(broker("t", null));
    when(rulesRepository.findByBrokerId("t")).thenReturn(Optional.empty());
    when(rulesRepository.save(any(BrokerRules.class))).thenAnswer(i -> i.getArgument(0));
    service.setPoolRule(Actor.admin("a1"), "t", new PoolRule(d("100"), d("10"), d("20")));
  }

  @Test
  void rulesChangedEmailSkippedWhenOff() {
    service.emailBrokerEnabled = false;
    changePool();
    verify(noticeRepository).save(any(BrokerNotice.class));
    verify(messaging, never()).sendEmail(any(EmailSender.class), anyString(), anyString(), anyString(), anyMap());
  }

  @Test
  void rulesChangedEmailSkippedWhenNoBrokerKey() {
    when(messaging.canSend(EmailSender.BROKER)).thenReturn(false);
    changePool();
    verify(noticeRepository).save(any(BrokerNotice.class));
    verify(messaging, never()).sendEmail(any(EmailSender.class), anyString(), anyString(), anyString(), anyMap());
  }

  @Test
  void savingAnUnchangedValueWritesNothing() {
    found(broker("t", null));
    when(rulesRepository.findByBrokerId("t")).thenReturn(Optional.of(BrokerRules.builder().brokerId("t")
        .poolRule(new PoolRule(d("100.00"), d("10.00"), d("20.00"))).build()));

    service.setPoolRule(Actor.admin("a1"), "t", new PoolRule(d("100"), d("10"), d("20")));

    verify(rulesRepository, never()).save(any());
    verify(changeRepository, never()).save(any());
    verify(noticeRepository, never()).save(any());
    verify(messaging, never()).sendEmail(any(EmailSender.class), anyString(), anyString(), anyString(), anyMap());
  }

  @Test
  void poolRuleOnAChildAndCommissionRuleOnATopLevelAreRejected() {
    found(broker("t", null), broker("c", "t", "t"));
    assertThatThrownBy(() -> service.setPoolRule(Actor.admin("a1"), "c", new PoolRule(d("1"), d("1"), d("1"))))
        .hasMessage("Only a top-level broker has a pool rule");
    assertThatThrownBy(() -> service.setCommissionRule(Actor.admin("a1"), "t",
        new CommissionRule(d("1"), d("1"), d("1"))))
        .hasMessage("A top-level broker has a pool rule, not a commission rule");
    verify(rulesRepository, never()).save(any());
  }

  @Test
  void onlyAdminSetsPoolRule() {
    found(broker("t", null));
    assertThatThrownBy(() -> service.setPoolRule(Actor.broker("t"), "t", new PoolRule(d("1"), d("1"), d("1"))))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void parentSetsChildCommissionButASiblingOrTheChildItselfCannot() {
    found(broker("c", "t", "t"), broker("t", null));
    when(rulesRepository.findByBrokerId("c")).thenReturn(Optional.empty());
    when(rulesRepository.save(any(BrokerRules.class))).thenAnswer(i -> i.getArgument(0));

    BrokerRules saved = service.setCommissionRule(Actor.broker("t"), "c", new CommissionRule(d("30"), d("20"), d("20")));
    assertThat(saved.getCommissionRule().marginCut()).isEqualByComparingTo("30");

    assertThatThrownBy(() -> service.setCommissionRule(Actor.broker("sib"), "c",
        new CommissionRule(d("1"), d("1"), d("1")))).hasMessage("Broker not found");
    assertThatThrownBy(() -> service.setCommissionRule(Actor.broker("c"), "c",
        new CommissionRule(d("1"), d("1"), d("1")))).hasMessage("Broker not found");
  }

  @Test
  void childRightsAreCheckedAgainstTheParentsEffectiveRights() {
    BrokerUser parent = broker("p", "t", "t");
    found(broker("g", "p", "t", "p"), parent);
    when(rightsResolver.effective(parent)).thenReturn(List.of(new SellRight("STARTER", d("20.00"))));

    assertThatThrownBy(() -> service.setSellRights(Actor.broker("p"), "g", List.of(new SellRight("STARTER", d("25")))))
        .hasMessage("Discount for STARTER cannot be more than 20.00%");
    assertThatThrownBy(() -> service.setSellRights(Actor.broker("p"), "g", List.of(new SellRight("GROWTH", d("5")))))
        .hasMessage("Plan GROWTH is not in your own selling rights");
    verify(rulesRepository, never()).save(any());
  }

  @Test
  void adminSetsAnyBrokersRightsAndTopLevelNeedsNoParentCheck() {
    found(broker("t", null));
    when(rulesRepository.findByBrokerId("t")).thenReturn(Optional.empty());
    when(rulesRepository.save(any(BrokerRules.class))).thenAnswer(i -> i.getArgument(0));

    BrokerRules saved = service.setSellRights(Actor.admin("a1"), "t", List.of(new SellRight("starter", d("40"))));

    assertThat(saved.getSellRights()).containsExactly(new SellRight("STARTER", d("40.00")));
    verify(rightsResolver, never()).effective(any());
  }

  @Test
  void anAdminCannotSetAChildsCommissionOrSellRightsOnlyItsParentCan() {
    found(broker("c", "t", "t"));

    assertThatThrownBy(() -> service.setCommissionRule(Actor.admin("a1"), "c",
        new CommissionRule(d("1"), d("1"), d("1")))).isInstanceOf(ValidationException.class)
        .hasMessage("Only this broker's parent can change its rules");
    assertThatThrownBy(() -> service.setSellRights(Actor.admin("a1"), "c", List.of(new SellRight("STARTER", d("10")))))
        .isInstanceOf(ValidationException.class).hasMessage("Only this broker's parent can change its rules");
    verify(rulesRepository, never()).save(any());
  }

  @Test
  void aBrokerCannotSetItsOwnTopLevelRights() {
    found(broker("t", null));
    assertThatThrownBy(() -> service.setSellRights(Actor.broker("t"), "t", List.of()))
        .hasMessage("Broker not found");
  }

  @Test
  void aBrokerReadsOnlyItsOwnDirectChildrensRules() {
    found(broker("c", "t", "t"), broker("g", "c", "t", "c"), broker("t", null));
    when(rulesRepository.findByBrokerId("c")).thenReturn(Optional.empty());
    assertThat(service.viewForParent("t", "c").brokerId()).isEqualTo("c");
    assertThatThrownBy(() -> service.viewForParent("t", "g")).hasMessage("Broker not found");
    assertThatThrownBy(() -> service.viewForParent("sib", "c")).hasMessage("Broker not found");
  }

  @Test
  void aSuspendedOrRejectedParentCannotEditItsChildrensRules() {
    for (BrokerStatus status : List.of(BrokerStatus.SUSPENDED, BrokerStatus.REJECTED, BrokerStatus.PENDING)) {
      BrokerUser parent = broker("t", null);
      parent.setStatus(status);
      found(broker("c", "t", "t"), parent);
      assertThatThrownBy(() -> service.setCommissionRule(Actor.broker("t"), "c",
          new CommissionRule(d("1"), d("1"), d("1")))).isInstanceOf(ValidationException.class)
          .hasMessage("Only approved brokers can change rules");
      assertThatThrownBy(() -> service.setSellRights(Actor.broker("t"), "c", List.of()))
          .hasMessage("Only approved brokers can change rules");
      assertThatThrownBy(() -> service.viewForParent("t", "c")).hasMessage("Only approved brokers can change rules");
    }
    verify(rulesRepository, never()).save(any());
  }

  @Test
  void descendantsWhoseEffectiveRightsShrinkAreToldOnceTheOthersAreNot() {
    BrokerUser top = broker("t", null);
    BrokerUser shrinks = broker("c", "t", "t");
    BrokerUser same = broker("g", "t", "t");
    found(top);
    when(brokerUserRepository.findByAncestorIdsContaining("t")).thenReturn(List.of(shrinks, same));
    when(rightsResolver.effective(shrinks)).thenReturn(List.of(new SellRight("STARTER", d("40.00"))),
        List.of(new SellRight("STARTER", d("30.00"))));
    when(rightsResolver.effective(same)).thenReturn(List.of(new SellRight("GROWTH", d("10.00"))));
    when(rulesRepository.findByBrokerId("t")).thenReturn(Optional.of(BrokerRules.builder().brokerId("t")
        .sellRights(List.of(new SellRight("STARTER", d("40.00")))).build()));
    when(rulesRepository.save(any(BrokerRules.class))).thenAnswer(i -> i.getArgument(0));

    service.setSellRights(Actor.admin("a1"), "t", List.of(new SellRight("STARTER", d("30"))));

    ArgumentCaptor<BrokerNotice> notices = ArgumentCaptor.forClass(BrokerNotice.class);
    verify(noticeRepository, times(2)).save(notices.capture());
    assertThat(notices.getAllValues()).extracting(BrokerNotice::getBrokerId).containsExactly("t", "c");
    verify(messaging).sendEmail(eq(EmailSender.BROKER), eq("c@x.in"), anyString(), anyString(), anyMap());
  }

  @Test
  void aBrokerWithNoRulesRecordGetsEmptyRightsListsNotNull() {
    BrokerUser c = broker("c", "t", "t");
    found(c);
    when(rulesRepository.findByBrokerId("c")).thenReturn(Optional.empty());
    when(rightsResolver.effective(c)).thenReturn(List.of());
    assertThat(service.view("c").sellRights()).isNotNull().isEmpty();
    assertThat(BrokerRules.builder().build().getSellRights()).isNotNull().isEmpty();
  }

  @Test
  void aBrokerMarksOnlyItsOwnNoticeRead() {
    BrokerNotice mine = BrokerNotice.builder().id("n1").brokerId("c").build();
    when(noticeRepository.findById("n1")).thenReturn(Optional.of(mine));
    service.markNoticeRead("c", "n1");
    assertThat(mine.getReadAt()).isEqualTo(NOW);
    assertThatThrownBy(() -> service.markNoticeRead("other", "n1")).hasMessage("Notice not found");
  }

  @Test
  void nobodyCanGiveSellingRightsOnAnHrPlan() {
    BrokerUser top = broker("t", null);
    found(top, broker("c", "t", "t"));
    when(brokerPlans.hrPlanCodes(Set.of("HR_SALARY", "STARTER"))).thenReturn(Set.of("HR_SALARY"));
    List<SellRight> rights = List.of(new SellRight("hr_salary", d("10")), new SellRight("STARTER", d("10")));

    assertThatThrownBy(() -> service.setSellRights(Actor.admin("a1"), "t", rights))
        .isInstanceOf(ValidationException.class).hasMessage("Brokers cannot sell HR plans: HR_SALARY");
    assertThatThrownBy(() -> service.setSellRights(Actor.broker("t"), "c", rights))
        .isInstanceOf(ValidationException.class).hasMessage("Brokers cannot sell HR plans: HR_SALARY");
    verify(rulesRepository, never()).save(any());
  }
}
