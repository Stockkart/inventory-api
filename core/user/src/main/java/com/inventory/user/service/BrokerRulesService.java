package com.inventory.user.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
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
import com.inventory.user.rest.dto.response.BrokerNoticeResponse;
import com.inventory.user.rest.dto.response.BrokerRuleChangeResponse;
import com.inventory.user.rest.dto.response.BrokerRulesResponse;
import com.inventory.user.validation.BrokerRulesValidator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Setting a broker's pool rule (admin, top-level only), commission rule (its parent only) and sell
 * rights (admin for a top-level broker, otherwise its parent inside the parent's own effective rights).
 * Nobody can give rights on an HR plan. A sell right's percent is a share of the room between the plan
 * price and its base price: 100% is the base price. A real change is logged, audited, shown to the broker
 * as a notice and emailed; an unchanged save writes nothing.
 */
@Service
public class BrokerRulesService {

  static final String NOT_FOUND = "Broker not found";
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Comparator<SellRight> BY_PLAN = Comparator.comparing(SellRight::planCode);
  private static final Function<BrokerRules, List<SellRight>> SELL_RIGHTS_GET =
      r -> r.getSellRights() == null ? null : r.getSellRights().stream().sorted(BY_PLAN).toList();

  @Autowired
  private BrokerUserRepository brokerUserRepository;
  @Autowired
  private BrokerRulesRepository rulesRepository;
  @Autowired
  private BrokerNoticeRepository noticeRepository;
  @Autowired
  private BrokerRuleChangeRepository changeRepository;
  @Autowired
  private BrokerRightsResolver rightsResolver;
  @Autowired
  private BrokerRulesValidator validator;
  @Autowired
  private AuditService auditService;
  @Autowired
  private Messaging messaging;
  @Autowired
  private BrokerPlanPort brokerPlans;

  @Value("${email.broker.enabled:true}")
  boolean emailBrokerEnabled = true;

  Clock clock = Clock.systemUTC();

  public BrokerRules get(String brokerId) {
    return rulesRepository.findByBrokerId(brokerId).orElseGet(() -> BrokerRules.builder().brokerId(brokerId).build());
  }

  public BrokerRules setPoolRule(Actor actor, String brokerId, PoolRule rule) {
    BrokerUser broker = find(brokerId);
    if (!actor.isAdmin()) {
      throw new ValidationException("Only an admin can set a pool rule");
    }
    if (broker.getParentBrokerId() != null) {
      throw new ValidationException("Only a top-level broker has a pool rule");
    }
    PoolRule clean = validator.pool(rule);
    return apply(actor, broker, "poolRule", clean, BrokerRules::getPoolRule, BrokerRules::setPoolRule);
  }

  public BrokerRules setCommissionRule(Actor actor, String brokerId, CommissionRule rule) {
    BrokerUser broker = find(brokerId);
    if (broker.getParentBrokerId() == null) {
      throw new ValidationException("A top-level broker has a pool rule, not a commission rule");
    }
    requireParent(actor, broker);
    CommissionRule clean = validator.commission(rule);
    return apply(actor, broker, "commissionRule", clean, BrokerRules::getCommissionRule, BrokerRules::setCommissionRule);
  }

  public BrokerRules setSellRights(Actor actor, String brokerId, List<SellRight> rights) {
    BrokerUser broker = find(brokerId);
    if (broker.getParentBrokerId() == null) {
      requireParentOrAdmin(actor, broker);
    } else {
      requireParent(actor, broker);
    }
    List<SellRight> clean = validator.sellRights(rights).stream().sorted(BY_PLAN).toList();
    Set<String> hrPlans = brokerPlans.hrPlanCodes(clean.stream().map(SellRight::planCode).collect(Collectors.toSet()));
    if (!hrPlans.isEmpty()) {
      throw new ValidationException("Brokers cannot sell HR plans: " + String.join(", ", new TreeSet<>(hrPlans)));
    }
    if (broker.getParentBrokerId() != null) {
      BrokerUser parent = brokerUserRepository.findById(broker.getParentBrokerId())
          .orElseThrow(() -> new ValidationException("The parent broker was not found"));
      validator.withinParent(clean, rightsResolver.effective(parent));
    }
    List<BrokerUser> below = brokerUserRepository.findByAncestorIdsContaining(brokerId);
    Map<String, List<SellRight>> before = new HashMap<>();
    below.forEach(d -> before.put(d.getId(), rightsResolver.effective(d)));
    BrokerRules saved = apply(actor, broker, "sellRights", clean, SELL_RIGHTS_GET, BrokerRules::setSellRights);
    for (BrokerUser d : below) {
      if (shrank(before.get(d.getId()), rightsResolver.effective(d))) {
        notify(d, "Your selling rights were reduced because a broker above you changed theirs. "
            + "New rules apply to future sales only.", clock.instant(), "BROKER_RIGHTS_REDUCED");
      }
    }
    return saved;
  }

  /** True when a plan was lost or its maximum discount lowered. */
  private static boolean shrank(List<SellRight> before, List<SellRight> after) {
    Map<String, BigDecimal> kept = new HashMap<>();
    after.forEach(r -> kept.put(r.planCode(), r.maxDiscountPercent()));
    return before.stream().anyMatch(b -> kept.get(b.planCode()) == null
        || kept.get(b.planCode()).compareTo(b.maxDiscountPercent()) < 0);
  }

  /** A move cut this broker's rights to fit under its new parent; already validated by the move. */
  void cutSellRights(Actor actor, BrokerUser broker, List<SellRight> rights) {
    apply(actor, broker, "sellRights", rights.stream().sorted(BY_PLAN).toList(), SELL_RIGHTS_GET, BrokerRules::setSellRights);
  }

  /** A move made this broker top-level: its commission rule no longer applies. */
  void clearCommissionRule(Actor actor, BrokerUser broker) {
    apply(actor, broker, "commissionRule", null, BrokerRules::getCommissionRule, BrokerRules::setCommissionRule);
  }

  /** A move put this broker under a parent: its pool rule no longer applies. */
  void clearPoolRule(Actor actor, BrokerUser broker) {
    apply(actor, broker, "poolRule", null, BrokerRules::getPoolRule, BrokerRules::setPoolRule);
  }

  /** The rules of any broker, with its effective rights (admin). */
  public BrokerRulesResponse view(String brokerId) {
    return toResponse(find(brokerId));
  }

  /** The caller's own rules. */
  public BrokerRulesResponse viewOwn(String brokerId) {
    return view(brokerId);
  }

  /** A direct child's rules; anyone else's reads as "not found" so a broker cannot probe the tree. */
  public BrokerRulesResponse viewForParent(String parentId, String childId) {
    BrokerUser child = find(childId);
    requireParentOrAdmin(Actor.broker(parentId), child);
    return toResponse(child);
  }

  public List<BrokerNoticeResponse> notices(String brokerId) {
    return noticeRepository.findByBrokerIdOrderByCreatedAtDesc(brokerId).stream().map(BrokerNoticeResponse::of).toList();
  }

  public void markNoticeRead(String brokerId, String noticeId) {
    BrokerNotice notice = noticeRepository.findById(noticeId).filter(n -> brokerId.equals(n.getBrokerId()))
        .orElseThrow(() -> new BaseException(ErrorCode.RESOURCE_NOT_FOUND, "Notice not found"));
    if (notice.getReadAt() == null) {
      notice.setReadAt(clock.instant());
      noticeRepository.save(notice);
    }
  }

  public List<BrokerRuleChangeResponse> changes(String brokerId) {
    return changeRepository.findByBrokerIdOrderByAtDesc(brokerId).stream().map(BrokerRuleChangeResponse::of).toList();
  }

  private BrokerRulesResponse toResponse(BrokerUser broker) {
    BrokerRules r = get(broker.getId());
    return new BrokerRulesResponse(broker.getId(), r.getPoolRule(), r.getCommissionRule(),
        r.getSellRights() == null ? List.of() : r.getSellRights(),
        rightsResolver.effective(broker), r.getUpdatedAt());
  }

  /** Only the broker's direct parent; an admin sets a top-level broker's rules and only reads a child's. */
  private void requireParent(Actor actor, BrokerUser broker) {
    if (actor.isAdmin()) {
      throw new ValidationException("Only this broker's parent can change its rules");
    }
    requireParentOrAdmin(actor, broker);
  }

  /** Admin, or the broker's direct parent; anyone else is told the broker does not exist. */
  private void requireParentOrAdmin(Actor actor, BrokerUser broker) {
    boolean parent = Actor.BROKER.equals(actor.type()) && actor.id() != null
        && actor.id().equals(broker.getParentBrokerId());
    if (!actor.isAdmin() && !parent) {
      throw new BaseException(ErrorCode.RESOURCE_NOT_FOUND, NOT_FOUND);
    }
    if (parent && brokerUserRepository.findById(actor.id()).map(BrokerUser::getStatus).orElse(null) != BrokerStatus.APPROVED) {
      throw new ValidationException("Only approved brokers can change rules");
    }
  }

  private <T> BrokerRules apply(Actor actor, BrokerUser broker, String field, T next,
      Function<BrokerRules, T> getter, BiConsumer<BrokerRules, T> setter) {
    BrokerRules rules = rulesRepository.findByBrokerId(broker.getId())
        .orElseGet(() -> BrokerRules.builder().brokerId(broker.getId()).build());
    T previous = getter.apply(rules);
    if (Objects.equals(previous, next)) {
      return rules;
    }
    Instant now = clock.instant();
    setter.accept(rules, next);
    rules.setUpdatedAt(now);
    rules.setUpdatedByType(actor.type());
    rules.setUpdatedById(actor.id());
    BrokerRules saved = rulesRepository.save(rules);
    changeRepository.save(BrokerRuleChange.builder().brokerId(broker.getId()).actorType(actor.type())
        .actorId(actor.id()).field(field).oldValueJson(json(previous)).newValueJson(json(next)).at(now).build());
    audit(actor, broker.getId(), field, previous, next);
    notify(broker, "Your selling rules were changed (" + label(field) + "). New rules apply to future sales only.",
        now, "BROKER_RULES_CHANGED");
    return saved;
  }

  private void notify(BrokerUser broker, String text, Instant now, String kind) {
    noticeRepository.save(BrokerNotice.builder().brokerId(broker.getId()).text(text).createdAt(now).build());
    // an email must not go out for a change a transaction later rolls back (a broker move)
    if (!emailBrokerEnabled || !messaging.canSend(EmailSender.BROKER)) {
      return;
    }
    MongoTx.afterCommit(() -> messaging.sendEmail(EmailSender.BROKER, broker.getEmail(), "Your selling rules were changed",
        "<p>Hello " + escape(broker.getName()) + ",</p><p>" + text + " Sign in to see the details.</p>",
        Map.of("kind", kind, "brokerId", broker.getId())));
  }

  private void audit(Actor actor, String brokerId, String field, Object before, Object after) {
    auditService.record(AuditEntry.builder()
        .actorUserId(actor.id())
        .actorType(actor.isAdmin() ? AuditUserType.ADMIN : AuditUserType.BROKER)
        .action("BROKER_RULE_CHANGED")
        .targetType(BrokerAdminService.TARGET_TYPE)
        .targetId(brokerId)
        .before(before == null ? null : Map.of(field, before))
        .after(Map.of(field, after))
        .source(actor.isAdmin() ? AuditSource.ADMIN_UI : AuditSource.BROKER_UI)
        .build());
  }

  private static String label(String field) {
    return switch (field) {
      case "poolRule" -> "pool rule";
      case "commissionRule" -> "commission rule";
      default -> "sell rights";
    };
  }

  private static String json(Object value) {
    try {
      return value == null ? null : JSON.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Could not log the rule change", e);
    }
  }

  private BrokerUser find(String brokerId) {
    return brokerUserRepository.findById(brokerId)
        .orElseThrow(() -> new BaseException(ErrorCode.RESOURCE_NOT_FOUND, NOT_FOUND));
  }

  private static String escape(String text) {
    return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
