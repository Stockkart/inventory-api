package com.inventory.hr.service;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.api.port.PlanFeaturePort;
import com.inventory.hr.domain.model.AttendanceRequest;
import com.inventory.hr.domain.model.LeaveRequest;
import com.inventory.hr.domain.model.ProfileChangeRequest;
import com.inventory.hr.domain.model.WorkerJoinRequest;
import com.inventory.hr.domain.model.enums.AttendanceRequestStatus;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.LeaveRequestStatus;
import com.inventory.hr.domain.model.enums.ProfileChangeStatus;
import com.inventory.hr.domain.model.enums.WorkerJoinStatus;
import com.inventory.user.api.WorkerAccounts.AccountView;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Who gets the Team section of the Stockkart Team app, and what it counts (team-app-manager R1,
 * R6). The app calls the web HR routes for everything the section shows, so this only answers the
 * same questions those routes ask: the account's effective HR permissions in its shop (the role
 * grid and the member's HR switch, {@link HrAccessService}) and the plan check the attendance
 * routes carry ({@link #TEAM_FEATURE}).
 *
 * <p>A WORKER account never has a Team section and costs no read here.
 */
@Slf4j
@Service
public class TeamAccessService {

  /** The approvals badge never shows more than this (R1.3). */
  static final int APPROVALS_CAP = 99;

  /**
   * The plan feature the Team section needs. The Team app is the attendance product and Team
   * today and attendance approvals sit behind this check on the web routes; offering the section
   * where they would answer 402 would show tiles that cannot open (R1.1).
   */
  static final PlanFeature TEAM_FEATURE = PlanFeature.BIOMETRIC_ATTENDANCE;

  /** Leave statuses an approver decides: new requests and cancellation requests (R2.1). */
  static final List<LeaveRequestStatus> LEAVE_WAITING =
      List.of(LeaveRequestStatus.PENDING, LeaveRequestStatus.CANCEL_REQUESTED);

  /**
   * A staff account's Team section: its shop and effective HR permissions (enum order).
   *
   * @param permissions never empty of permissions other than SELF_CHECK_IN
   */
  public record TeamAccess(String shopId, Set<HrPermission> permissions) {

    /** The APPROVERS bell rows this person may see, by the web bell's rule (R6.1). */
    public Set<HrNotificationType> approverTypes() {
      return HrNotificationService.approverTypesFor(permissions);
    }
  }

  @Autowired private HrAccessService hrAccessService;

  @Autowired private PlanFeaturePort planFeaturePort;

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private HrQueryRunner queryRunner;

  /**
   * The Team section of {@code account}, or empty when it has none: a WORKER account, no shop, no
   * HR permission but SELF_CHECK_IN, no longer a member of that shop, a plan without {@link
   * #TEAM_FEATURE}, or an expired plan or trial (R1.1, D1; owner, 28 Dec 2026). The permissions are read first because most staff logins stop
   * there; the plan is read only for those who would get the section.
   */
  public Optional<TeamAccess> of(AccountView account) {
    if (account == null || account.worker() || !StringUtils.hasText(account.shopId())) {
      return Optional.empty();
    }
    String shopId = account.shopId();
    Set<HrPermission> effective;
    try {
      effective = hrAccessService.permissions(account.userId(), shopId);
    } catch (ValidationException e) {
      // the account's shop no longer lists it as a member: nothing to manage there
      log.debug("[hr-team] {} has no access to shop {}", account.userId(), shopId);
      return Optional.empty();
    }
    if (effective == null || !decides(effective)) {
      return Optional.empty();
    }
    if (!planFeaturePort.allows(shopId, TEAM_FEATURE)) {
      return Optional.empty();
    }
    // expired plan or trial: the web routes the tiles call answer 402 PLAN_EXPIRED, so no tiles
    if (planFeaturePort.expired(shopId)) {
      return Optional.empty();
    }
    return Optional.of(new TeamAccess(shopId,
        Collections.unmodifiableSet(EnumSet.copyOf(effective))));
  }

  /**
   * Requests waiting that this person may decide, capped at {@link #APPROVALS_CAP} (R1.3): one
   * {@code count} per permitted kind on its {@code (shopId, status, …)} index, with the HR screen
   * time limit; a kind the person may not decide costs no read. The status filters are those of
   * the web lists the app opens (leave by status, {@code AttendanceRequestService.list}'s pending
   * count, {@code ProfileChangeService.list}'s default, the join inbox's pending count), so the
   * badge matches what the Approvals list shows.
   */
  public int approvals(TeamAccess team) {
    Set<HrPermission> p = team.permissions();
    String shopId = team.shopId();
    return queryRunner.read("team_approvals", () -> {
      long n = 0;
      if (p.contains(HrPermission.APPROVE_LEAVE)) {
        n += count(Criteria.where("shopId").is(shopId).and("status").in(LEAVE_WAITING),
            LeaveRequest.class);
      }
      if (p.contains(HrPermission.MARK_ATTENDANCE)) {
        n += count(Criteria.where("shopId").is(shopId).and("status")
            .is(AttendanceRequestStatus.PENDING), AttendanceRequest.class);
      }
      if (p.contains(HrPermission.ADD_EDIT_EMPLOYEES)) {
        n += count(Criteria.where("shopId").is(shopId).and("status")
            .is(ProfileChangeStatus.PENDING), ProfileChangeRequest.class);
        n += count(Criteria.where("shopId").is(shopId).and("status")
            .is(WorkerJoinStatus.PENDING), WorkerJoinRequest.class);
      }
      return (int) Math.min(n, APPROVALS_CAP);
    });
  }

  /** True when {@code permissions} hold anything but SELF_CHECK_IN (D1). */
  static boolean decides(Set<HrPermission> permissions) {
    for (HrPermission p : permissions) {
      if (p != HrPermission.SELF_CHECK_IN) {
        return true;
      }
    }
    return false;
  }

  private long count(Criteria criteria, Class<?> type) {
    Query query = Query.query(criteria);
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    return mongoTemplate.count(query, type);
  }
}
