package com.inventory.user.service;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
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
import com.inventory.user.mapper.BrokerMapper;
import com.inventory.user.rest.dto.request.BrokerMoveRequest;
import com.inventory.user.rest.dto.response.BrokerMovePreviewResponse;
import com.inventory.user.rest.dto.response.BrokerMovePreviewResponse.NarrowedRight;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.validation.BrokerRulesValidator;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Admin moves a broker, with its whole branch, under another broker or to the top. The new rule, the
 * parent change, the ancestor rewrite of the branch and the cuts to rights that no longer fit run in
 * one {@link MongoTx}. Applies to future sales only.
 */
@Service
public class BrokerMoveService {

  static final String TARGET_TYPE = "BROKER_USER";

  @Autowired
  private BrokerUserRepository brokerUserRepository;
  @Autowired
  private BrokerRulesRepository rulesRepository;
  @Autowired
  private BrokerRightsResolver rightsResolver;
  @Autowired
  private BrokerRulesService rulesService;
  @Autowired
  private BrokerRulesValidator validator;
  @Autowired
  private AuditService auditService;
  @Autowired
  private MongoTx mongoTx;

  Clock clock = Clock.systemUTC();

  /** What the move would cut; saves nothing. */
  public BrokerMovePreviewResponse preview(String brokerId, BrokerMoveRequest request) {
    MovePlan plan = plan(brokerId, request);
    return new BrokerMovePreviewResponse(plan.moved.size(), plan.narrowed);
  }

  public BrokerResponse move(String adminId, String brokerId, BrokerMoveRequest request) {
    return mongoTx.run(MongoTx.BROKER_MOVE, brokerId, () -> {
      MovePlan plan = plan(brokerId, request);
      Actor admin = Actor.admin(adminId);
      String oldParent = plan.oldParentId;
      var now = clock.instant();
      for (BrokerUser b : plan.moved) {
        b.setUpdatedAt(now);
        brokerUserRepository.save(b);
      }
      BrokerUser broker = plan.moved.get(0);
      if (plan.newParentId == null) {
        rulesService.clearCommissionRule(admin, broker);
        rulesService.setPoolRule(admin, brokerId, plan.poolRule);
      } else {
        rulesService.clearPoolRule(admin, broker);
        rulesService.setCommissionRule(admin, brokerId, plan.commissionRule);
      }
      for (BrokerUser b : plan.moved) {
        List<SellRight> cut = plan.cutRights.get(b.getId());
        if (cut != null) {
          rulesService.cutSellRights(admin, b, cut);
        }
      }
      auditService.record(AuditEntry.builder()
          .actorUserId(adminId)
          .actorType(AuditUserType.ADMIN)
          .action("BROKER_MOVED")
          .targetType(TARGET_TYPE)
          .targetId(brokerId)
          .before(Map.of("parentBrokerId", oldParent == null ? "" : oldParent))
          .after(Map.of("parentBrokerId", plan.newParentId == null ? "" : plan.newParentId,
              "brokersMoved", plan.moved.size()))
          .reason(request.getReason())
          .source(AuditSource.ADMIN_UI)
          .build());
      return BrokerMapper.toResponse(broker);
    });
  }

  private record MovePlan(String oldParentId, String newParentId, List<BrokerUser> moved,
      Map<String, List<SellRight>> cutRights, List<NarrowedRight> narrowed, PoolRule poolRule,
      CommissionRule commissionRule) {}

  /** Validates the move and works out every change, without saving. {@code moved} starts with the broker, then its branch top-down. */
  private MovePlan plan(String brokerId, BrokerMoveRequest request) {
    if (request == null) {
      throw new ValidationException("Request cannot be null");
    }
    BrokerUser broker = find(brokerId);
    String oldParent = broker.getParentBrokerId();
    BrokerUser newParent = null;
    if (request.getNewParentBrokerId() != null) {
      newParent = brokerUserRepository.findById(request.getNewParentBrokerId()).orElse(null);
      if (newParent != null && (newParent.getId().equals(brokerId)
          || (newParent.getAncestorIds() != null && newParent.getAncestorIds().contains(brokerId)))) {
        throw new ValidationException("A broker cannot be placed under itself or its own branch");
      }
      if (newParent == null || newParent.getStatus() != BrokerStatus.APPROVED) {
        throw new ValidationException("The new parent must be an approved broker");
      }
    }
    PoolRule pool = null;
    CommissionRule commission = null;
    if (newParent == null) {
      pool = validator.pool(request.getPoolRule());
    } else {
      commission = validator.commission(request.getCommissionRule());
    }

    List<String> newAncestors = new ArrayList<>();
    if (newParent != null) {
      if (newParent.getAncestorIds() != null) {
        newAncestors.addAll(newParent.getAncestorIds());
      }
      newAncestors.add(newParent.getId());
    }
    List<BrokerUser> descendants = new ArrayList<>(brokerUserRepository.findByAncestorIdsContaining(brokerId));
    // top-down, so a branch member is always handled after its parent
    descendants.sort(Comparator.comparingInt((BrokerUser d) -> d.getAncestorIds().size()));
    List<BrokerUser> moved = new ArrayList<>();
    broker.setParentBrokerId(newParent == null ? null : newParent.getId());
    broker.setAncestorIds(newAncestors);
    moved.add(broker);
    for (BrokerUser d : descendants) {
      List<String> chain = new ArrayList<>(newAncestors);
      chain.add(brokerId);
      chain.addAll(d.getAncestorIds().subList(d.getAncestorIds().indexOf(brokerId) + 1, d.getAncestorIds().size()));
      d.setAncestorIds(chain);
      moved.add(d);
    }

    Map<String, List<SellRight>> cutRights = new LinkedHashMap<>();
    List<NarrowedRight> narrowed = new ArrayList<>();
    cutBranch(moved, newParent, cutRights, narrowed);
    return new MovePlan(oldParent, newParent == null ? null : newParent.getId(), moved, cutRights, narrowed, pool, commission);
  }

  /**
   * Each member's rights are cut to its new parent's already-cut rights; the moved broker is cut to
   * the new parent's effective rights, or left alone when it becomes top-level. A broker with no rules
   * document has no rights, so its branch is cut to nothing.
   */
  private void cutBranch(List<BrokerUser> moved, BrokerUser newParent, Map<String, List<SellRight>> cutRights,
      List<NarrowedRight> narrowed) {
    Map<String, BrokerRules> rules = new HashMap<>();
    rulesRepository.findByBrokerIdIn(moved.stream().map(BrokerUser::getId).toList())
        .forEach(r -> rules.put(r.getBrokerId(), r));
    Map<String, List<SellRight>> result = new HashMap<>();
    for (BrokerUser b : moved) {
      BrokerRules own = rules.get(b.getId());
      List<SellRight> ownRights = own == null || own.getSellRights() == null ? List.of() : own.getSellRights();
      List<SellRight> limit = b == moved.get(0)
          ? (newParent == null ? null : rightsResolver.effective(newParent))
          : result.get(b.getParentBrokerId());
      List<SellRight> now = limit == null ? ownRights : BrokerRightsResolver.narrow(ownRights, limit);
      result.put(b.getId(), now);
      if (limit != null && own != null && own.getSellRights() != null && !same(ownRights, now)) {
        cutRights.put(b.getId(), now);
        Map<String, BigDecimal> kept = new HashMap<>();
        now.forEach(r -> kept.put(r.planCode(), r.maxDiscountPercent()));
        for (SellRight old : ownRights) {
          BigDecimal max = kept.get(old.planCode());
          if (max == null) {
            narrowed.add(new NarrowedRight(b.getId(), old.planCode(), old.maxDiscountPercent(), null, true));
          } else if (max.compareTo(old.maxDiscountPercent()) != 0) {
            narrowed.add(new NarrowedRight(b.getId(), old.planCode(), old.maxDiscountPercent(), max, false));
          }
        }
      }
    }
  }

  private static boolean same(List<SellRight> a, List<SellRight> b) {
    return a.size() == b.size() && a.stream().allMatch(x -> b.stream().anyMatch(
        y -> Objects.equals(x.planCode(), y.planCode()) && x.maxDiscountPercent().compareTo(y.maxDiscountPercent()) == 0));
  }

  private BrokerUser find(String id) {
    return brokerUserRepository.findById(id)
        .orElseThrow(() -> new BaseException(ErrorCode.RESOURCE_NOT_FOUND, "Broker not found"));
  }
}
