package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.event.ShopSignals;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.tx.MongoTx;
import com.inventory.hr.domain.model.HrNotification;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.NotificationAudience;
import com.inventory.hr.rest.dto.response.HrAccountNotificationsResponse;
import com.inventory.hr.rest.dto.response.HrNotificationResponse;
import com.inventory.hr.rest.dto.response.HrNotificationsResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * The small HR inbox (R6.9, design "In-app leave notifications"; worker-app R4.13, R10): USER rows
 * go to one person, APPROVERS rows are written once per new request and shown to whoever holds the
 * permission that decides that kind of request when reading ({@code APPROVE_LEAVE} for leave,
 * {@code ADD_EDIT_EMPLOYEES} for join requests). Not SSE, because {@code EventService} broadcasts
 * to every browser of a shop. Texts carry names, the shop name, dates and the rejection reason
 * only, never pay, phone numbers or e-mail addresses ({@link WorkerNotificationTexts}).
 *
 * <p>Two ways to read: {@link #listForCaller} is the shop-scoped web bell; {@link #listForAccount}
 * is the Stockkart Team app's view, per account across shops, because a worker with a pending
 * request has no shop context yet.
 *
 * <p>Writing a notification never fails the action it reports: a failed insert is logged and
 * dropped.
 */
@Slf4j
@Service
public class HrNotificationService {

  static final int PAGE_SIZE = 20;

  /** Approver rows a holder of {@code APPROVE_LEAVE} sees. */
  static final Set<HrNotificationType> LEAVE_TYPES = EnumSet.of(HrNotificationType.LEAVE_REQUESTED,
      HrNotificationType.LEAVE_APPROVED, HrNotificationType.LEAVE_REJECTED,
      HrNotificationType.LEAVE_CANCEL_REQUESTED);

  /** Approver rows a holder of {@code ADD_EDIT_EMPLOYEES} sees (worker-app R10.5). */
  static final Set<HrNotificationType> JOIN_APPROVER_TYPES =
      EnumSet.of(HrNotificationType.JOIN_REQUEST_RECEIVED);

  /** Approver rows a holder of {@code ADD_EDIT_EMPLOYEES} sees (profile changes, R10.3). */
  static final Set<HrNotificationType> PROFILE_CHANGE_APPROVER_TYPES =
      EnumSet.of(HrNotificationType.PROFILE_CHANGE_REQUESTED);

  /** Rows to the worker about their own profile change request (team-app-fixes R10.3). */
  static final Set<HrNotificationType> PROFILE_CHANGE_WORKER_TYPES = EnumSet.of(
      HrNotificationType.PROFILE_CHANGE_APPROVED, HrNotificationType.PROFILE_CHANGE_REJECTED);

  /** Approver rows a holder of {@code MARK_ATTENDANCE} sees (attendance requests, phase 2). */
  static final Set<HrNotificationType> ATTENDANCE_APPROVER_TYPES =
      EnumSet.of(HrNotificationType.ATTENDANCE_REQUESTED);

  /** Approver rows a holder of {@code MARK_ATTENDANCE} sees (away-alerts L4.3). */
  static final Set<HrNotificationType> PRESENCE_APPROVER_TYPES =
      EnumSet.of(HrNotificationType.PRESENCE_AWAY);

  /** Approver rows a holder of {@code APPROVE_LEAVE} or {@code MARK_ATTENDANCE} sees. */
  static final Set<HrNotificationType> CLOSING_APPROVER_TYPES =
      EnumSet.of(HrNotificationType.ATTENDANCE_CLOSING_SOON);

  /** Approver rows a holder of {@code RUN_PAYROLL} sees (payroll-cycle P3.2–P3.3). */
  static final Set<HrNotificationType> PAYROLL_APPROVER_TYPES = EnumSet.of(
      HrNotificationType.PAYROLL_REVIEW_OPEN, HrNotificationType.PAYROLL_REVIEW_OVERDUE,
      HrNotificationType.PAY_QUERY);

  /** Shop rows for each of several workers, written by {@link #notifyWorkers}. */
  static final Set<HrNotificationType> MANY_WORKER_TYPES = EnumSet.of(
      HrNotificationType.LEAVE_DEADLINE_SOON, HrNotificationType.PAYSLIP_READY,
      HrNotificationType.SALARY_PAID, HrNotificationType.ATTENDANCE_MARKED);

  /** Rows addressed to a worker's account (worker-app R10.2); written by {@link #notifyUser}. */
  static final Set<HrNotificationType> WORKER_TYPES = EnumSet.of(
      HrNotificationType.JOIN_REQUEST_APPROVED, HrNotificationType.JOIN_REQUEST_REJECTED,
      HrNotificationType.PROFILE_REQUESTED);

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private HrAccessService hrAccessService;

  @Autowired private HrQueryRunner queryRunner;

  /** The web's live stream; absent in tests and modules without it (then tabs just poll). */
  @Autowired(required = false) private ShopSignals shopSignals;

  /** A row for one user about a leave request (the requester on a decision). */
  public void notifyUser(String shopId, String recipientUserId, HrNotificationType type,
      String leaveRequestId, String text) {
    if (recipientUserId == null) {
      return;
    }
    insert(row(shopId, NotificationAudience.USER, recipientUserId, type, leaveRequestId, null,
        text));
  }

  /**
   * A row for a worker's account (worker-app R4.13, R8.7, R10.2): one of {@link #WORKER_TYPES}.
   * Addressed to the account, not to a shop, because the worker reads it through {@link
   * #listForAccount} whether or not they belong to a shop yet; {@code shopId} is therefore null
   * and the row does not appear in the shop-scoped {@link #listForCaller}.
   *
   * @param joinRequestId the {@code hr_join_requests} row this is about; null for {@code
   *     PROFILE_REQUESTED}
   */
  public void notifyUser(String recipientUserId, HrNotificationType type, String text,
      String joinRequestId) {
    if (!WORKER_TYPES.contains(type)) {
      throw new IllegalArgumentException(type + " is not a worker-facing notification type");
    }
    if (recipientUserId == null) {
      return;
    }
    insert(row(null, NotificationAudience.USER, recipientUserId, type, null, joinRequestId, text));
  }

  /**
   * Attendance requests (phase 2): {@code ATTENDANCE_REQUESTED} goes to the shop's MARK_ATTENDANCE
   * holders; a decision goes to the worker who asked, as a shop row (it also shows in their
   * account inbox, which lists every USER row of the account).
   */
  public void notifyAttendanceRequest(String shopId, String recipientUserId,
      HrNotificationType type, String attendanceRequestId, String text) {
    boolean toApprovers = ATTENDANCE_APPROVER_TYPES.contains(type);
    if (!toApprovers && recipientUserId == null) {
      return;
    }
    HrNotification n = row(shopId, toApprovers ? NotificationAudience.APPROVERS
        : NotificationAudience.USER, toApprovers ? null : recipientUserId, type, null, null, text);
    n.setAttendanceRequestId(attendanceRequestId);
    insert(n);
  }

  /**
   * Profile change requests (team-app-fixes R10.3): {@code PROFILE_CHANGE_REQUESTED} is one
   * APPROVERS row for the shop's ADD_EDIT_EMPLOYEES holders; a decision is a USER row for the
   * worker who asked (it also shows in their account inbox).
   */
  public void notifyProfileChange(String shopId, String recipientUserId, HrNotificationType type,
      String profileChangeRequestId, String text) {
    boolean toApprovers = PROFILE_CHANGE_APPROVER_TYPES.contains(type);
    if (!toApprovers && !PROFILE_CHANGE_WORKER_TYPES.contains(type)) {
      throw new IllegalArgumentException(type + " is not a profile change type");
    }
    if (!toApprovers && recipientUserId == null) {
      return;
    }
    HrNotification n = row(shopId, toApprovers ? NotificationAudience.APPROVERS
        : NotificationAudience.USER, toApprovers ? null : recipientUserId, type, null, null, text);
    n.setProfileChangeRequestId(profileChangeRequestId);
    insert(n);
  }

  /**
   * Notices (phase 3): one NOTICE row per recipient, written in one insert. The rows are shop rows
   * (they also show in each recipient's account inbox, which lists every USER row of the account).
   * Like every notification, a failed write is logged and dropped: the notice itself is in {@code
   * hr_notices} and the app's Notices list reads it from there.
   */
  public void notifyNotice(String shopId, Collection<String> recipientUserIds, String noticeId,
      String text) {
    List<HrNotification> rows = new ArrayList<>();
    for (String userId : recipientUserIds) {
      if (userId != null) {
        HrNotification n = row(shopId, NotificationAudience.USER, userId, HrNotificationType.NOTICE,
            null, null, text);
        n.setNoticeId(noticeId);
        rows.add(n);
      }
    }
    if (rows.isEmpty()) {
      return;
    }
    try {
      mongoTemplate.insertAll(rows);
      signal(shopId);
    } catch (RuntimeException e) {
      log.error("[hr-notification] could not write NOTICE rows for notice {}: {}", noticeId,
          e.getMessage());
    }
  }

  /**
   * Payroll-cycle reminders (P3): one APPROVERS row for the shop (shown by permission, see {@link
   * #approverTypesFor}) or one USER row per worker, with no request behind them.
   */
  public void notifyCycleApprovers(String shopId, HrNotificationType type, String text) {
    if (!CLOSING_APPROVER_TYPES.contains(type) && !PAYROLL_APPROVER_TYPES.contains(type)) {
      throw new IllegalArgumentException(type + " is not a payroll-cycle approver type");
    }
    insert(row(shopId, NotificationAudience.APPROVERS, null, type, null, null, text));
  }

  /**
   * Away alerts (away-alerts L4.3): {@code PRESENCE_AWAY} to the people who mark attendance, or
   * {@code PRESENCE_AWAY_SELF} to the worker's own login ({@code recipientUserId}). Never fails
   * the caller.
   */
  public void notifyPresenceAway(String shopId, HrNotificationType type, String recipientUserId,
      String text) {
    if (type == HrNotificationType.PRESENCE_AWAY) {
      insert(row(shopId, NotificationAudience.APPROVERS, null, type, null, null, text));
    } else if (type == HrNotificationType.PRESENCE_AWAY_SELF) {
      notifyUser(shopId, recipientUserId, type, null, text);
    } else {
      throw new IllegalArgumentException(type + " is not an Away alerts type");
    }
  }

  /** One {@code LEAVE_DEADLINE_SOON} row per worker, in one insert. */
  public void notifyWorkers(String shopId, Collection<String> userIds, HrNotificationType type,
      String text) {
    Map<String, String> texts = new LinkedHashMap<>();
    for (String userId : userIds) {
      texts.put(userId, text);
    }
    notifyWorkers(shopId, texts, type);
  }

  /**
   * One row per worker with its own text (payslip ready, salary paid, attendance marked), in one
   * insert. Never fails the caller: a failed write is logged and dropped.
   *
   * @param textByUserId the recipient account → the text for them
   */
  public void notifyWorkers(String shopId, Map<String, String> textByUserId,
      HrNotificationType type) {
    if (!MANY_WORKER_TYPES.contains(type)) {
      throw new IllegalArgumentException(type + " is not a shop-to-worker type");
    }
    List<HrNotification> rows = new ArrayList<>();
    for (Map.Entry<String, String> e : textByUserId.entrySet()) {
      if (e.getKey() != null) {
        rows.add(row(shopId, NotificationAudience.USER, e.getKey(), type, null, null,
            e.getValue()));
      }
    }
    if (rows.isEmpty()) {
      return;
    }
    try {
      mongoTemplate.insertAll(rows);
    } catch (RuntimeException e) {
      log.error("[hr-notification] could not write {} rows for shop {}: {}", type, shopId,
          e.getMessage());
    }
  }

  /**
   * A worker's "something looks wrong" for the month under review (team-app-pay A6.2): one
   * APPROVERS row shown to RUN_PAYROLL holders.
   */
  public void notifyPayQuery(String shopId, String senderUserId, String text) {
    HrNotification n = row(shopId, NotificationAudience.APPROVERS, null,
        HrNotificationType.PAY_QUERY, null, null, text);
    n.setSenderUserId(senderUserId);
    insert(n);
  }

  /** {@code PAY_QUERY} rows the worker sent since {@code since} (its daily limit). */
  public long payQueriesSince(String shopId, String senderUserId, Instant since) {
    Query q = Query.query(Criteria.where("shopId").is(shopId).and("type")
        .is(HrNotificationType.PAY_QUERY).and("senderUserId").is(senderUserId)
        .and("createdAt").gt(since));
    q.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    return mongoTemplate.count(q, HrNotification.class);
  }

  /** A withdrawn notice: its rows go, so the banner disappears from every phone (R3.2). */
  public void removeNotice(String shopId, String noticeId) {
    try {
      mongoTemplate.remove(Query.query(Criteria.where("shopId").is(shopId).and("noticeId")
          .is(noticeId).and("type").is(HrNotificationType.NOTICE)), HrNotification.class);
      signal(shopId);
    } catch (RuntimeException e) {
      log.error("[hr-notification] could not remove NOTICE rows for notice {}: {}", noticeId,
          e.getMessage());
    }
  }

  /**
   * A withdrawn or replaced profile change request (team-app-fixes R10.2): its approver bell row
   * goes, so approvers never see two rows for one worker or open one with nothing to decide.
   * Never fails the caller.
   */
  public void removeProfileChangeRequested(String shopId, String profileChangeRequestId) {
    try {
      mongoTemplate.remove(Query.query(Criteria.where("shopId").is(shopId)
          .and("profileChangeRequestId").is(profileChangeRequestId)
          .and("type").is(HrNotificationType.PROFILE_CHANGE_REQUESTED)), HrNotification.class);
      signal(shopId);
    } catch (RuntimeException e) {
      log.error("[hr-notification] could not remove the bell row of profile change {}: {}",
          profileChangeRequestId, e.getMessage());
    }
  }

  /**
   * A withdrawn cancellation request (team-app-fixes R8.5): the approvers' {@code
   * LEAVE_CANCEL_REQUESTED} row for that leave goes, so nobody opens it with nothing to decide.
   * Never fails the caller.
   */
  public void removeLeaveCancelRequested(String shopId, String leaveRequestId) {
    try {
      mongoTemplate.remove(Query.query(Criteria.where("shopId").is(shopId)
          .and("leaveRequestId").is(leaveRequestId)
          .and("type").is(HrNotificationType.LEAVE_CANCEL_REQUESTED)), HrNotification.class);
      signal(shopId);
    } catch (RuntimeException e) {
      log.error("[hr-notification] could not remove the cancel bell row of leave {}: {}",
          leaveRequestId, e.getMessage());
    }
  }

  /** The recipient opened the notice in the app: its banner row is read too. */
  public void markNoticeRead(String userId, String shopId, String noticeId) {
    mongoTemplate.updateMulti(Query.query(Criteria.where("shopId").is(shopId).and("noticeId")
            .is(noticeId).and("recipientUserId").is(userId)),
        new Update().addToSet("readByUserIds", userId), HrNotification.class);
  }

  /**
   * One row for every approver of the shop (a new request).
   *
   * @param refId the request the row is about: stored as {@code joinRequestId} for {@code
   *     JOIN_REQUEST_RECEIVED} and as {@code leaveRequestId} for every other type
   */
  public void notifyApprovers(String shopId, HrNotificationType type, String text, String refId) {
    boolean join = JOIN_APPROVER_TYPES.contains(type);
    insert(row(shopId, NotificationAudience.APPROVERS, null, type, join ? null : refId,
        join ? refId : null, text));
  }

  /**
   * The caller's rows newer than {@code since}, at most 20: own USER rows, plus APPROVERS rows of
   * the kinds the caller may decide now (leave rows with APPROVE_LEAVE, join-request rows with
   * ADD_EDIT_EMPLOYEES). The permissions are resolved once up front, so a poll is one permission
   * resolve plus one query whatever the window holds: approvers read both branches, everyone else
   * only their own rows (approver rows never take places in their page).
   *
   * <p>Without {@code since} the newest 20 are returned; with it the oldest 20 newer than the
   * cursor, so a burst of more than 20 rows is delivered over the next polls instead of skipped.
   */
  public HrNotificationsResponse listForCaller(String userId, String shopId, Instant since) {
    HrPermissionGuard.requireContext(userId, shopId);
    Set<HrNotificationType> approverTypes =
        approverTypesFor(hrAccessService.permissions(userId, shopId));
    return queryRunner.read("hr_notifications", () -> {
      Criteria mine = Criteria.where("shopId").is(shopId).and("recipientUserId").is(userId);
      Criteria approvers = Criteria.where("shopId").is(shopId).and("audience")
          .is(NotificationAudience.APPROVERS).and("type").in(approverTypes);
      if (since != null) {
        mine = mine.and("createdAt").gt(since);
        approvers = approvers.and("createdAt").gt(since);
      }
      // non-approvers: their own branch only, so 20 approver rows can never hide their own
      // decisions and no second read is needed
      Query query = Query.query(
              approverTypes.isEmpty() ? mine : new Criteria().orOperator(mine, approvers))
          .with(Sort.by(since == null ? Sort.Direction.DESC : Sort.Direction.ASC, "createdAt"))
          .limit(PAGE_SIZE);
      query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      List<HrNotification> found = mongoTemplate.find(query, HrNotification.class);

      Instant cursor = since;
      List<HrNotificationResponse> items = new ArrayList<>();
      for (HrNotification n : found) {
        cursor = later(cursor, n.getCreatedAt());
        items.add(toResponse(n, userId));
      }
      return new HrNotificationsResponse(items, cursor);
    });
  }

  /** The approver-row types the caller may see, by permission (worker-app R10.5). */
  static Set<HrNotificationType> approverTypesFor(Set<HrPermission> permissions) {
    Set<HrNotificationType> types = EnumSet.noneOf(HrNotificationType.class);
    if (permissions.contains(HrPermission.APPROVE_LEAVE)) {
      types.addAll(LEAVE_TYPES);
    }
    if (permissions.contains(HrPermission.ADD_EDIT_EMPLOYEES)) {
      types.addAll(JOIN_APPROVER_TYPES);
      types.addAll(PROFILE_CHANGE_APPROVER_TYPES);
    }
    if (permissions.contains(HrPermission.MARK_ATTENDANCE)) {
      types.addAll(ATTENDANCE_APPROVER_TYPES);
      types.addAll(PRESENCE_APPROVER_TYPES);
    }
    if (permissions.contains(HrPermission.MARK_ATTENDANCE)
        || permissions.contains(HrPermission.APPROVE_LEAVE)) {
      types.addAll(CLOSING_APPROVER_TYPES);
    }
    if (permissions.contains(HrPermission.RUN_PAYROLL)) {
      types.addAll(PAYROLL_APPROVER_TYPES);
    }
    return types;
  }

  /**
   * The account's own USER rows across every shop, unread first, then newest first, at most
   * {@code limit} (clamped to 1..20), with the total still unread (worker-app R10.1). Needs no shop
   * context: a worker with a pending request has none. Two index walks on {@code recipient_created}
   * (recipientUserId, createdAt desc): the unread rows, then, only when the page has room left, the
   * read ones.
   */
  public HrAccountNotificationsResponse listForAccount(String userId, int limit) {
    requireUser(userId);
    int size = Math.max(1, Math.min(limit, PAGE_SIZE));
    return queryRunner.read("hr_notifications_account", () -> {
      Query unreadCount = Query.query(ownRows(userId, false));
      unreadCount.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      long unread = mongoTemplate.count(unreadCount, HrNotification.class);
      List<HrNotification> found = new ArrayList<>(
          mongoTemplate.find(page(ownRows(userId, false), size), HrNotification.class));
      if (found.size() < size) {
        found.addAll(
            mongoTemplate.find(page(ownRows(userId, true), size - found.size()),
                HrNotification.class));
      }
      List<HrNotificationResponse> items = new ArrayList<>();
      for (HrNotification n : found) {
        items.add(toResponse(n, userId));
      }
      return new HrAccountNotificationsResponse(items, unread);
    });
  }

  /**
   * The Team app's bell for an owner or manager (team-app-manager R6.1): the account's own USER
   * rows across shops, as {@link #listForAccount(String, int)} lists them, plus the APPROVERS rows
   * of {@code shopId} whose type is in {@code approverTypes}, which are exactly the approver rows
   * the web bell ({@link #listForCaller}) shows this person. Unread first, then newest first, at
   * most {@code limit} (clamped to 1..20), with the total still unread across both kinds. Each
   * read is one {@code $or} of the two branches, each branch on its own index ({@code
   * recipient_created}, {@code shop_audience_created}), so the reads are the same three as the
   * worker's. Without approver types it is {@link #listForAccount(String, int)}.
   */
  public HrAccountNotificationsResponse listForAccount(String userId, int limit, String shopId,
      Set<HrNotificationType> approverTypes) {
    if (shopId == null || approverTypes == null || approverTypes.isEmpty()) {
      return listForAccount(userId, limit);
    }
    requireUser(userId);
    int size = Math.max(1, Math.min(limit, PAGE_SIZE));
    return queryRunner.read("hr_notifications_account", () -> {
      Query unreadCount = Query.query(ownAndApproverRows(userId, shopId, approverTypes, false));
      unreadCount.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      long unread = mongoTemplate.count(unreadCount, HrNotification.class);
      List<HrNotification> found = new ArrayList<>(mongoTemplate.find(
          page(ownAndApproverRows(userId, shopId, approverTypes, false), size),
          HrNotification.class));
      if (found.size() < size) {
        found.addAll(mongoTemplate.find(
            page(ownAndApproverRows(userId, shopId, approverTypes, true), size - found.size()),
            HrNotification.class));
      }
      List<HrNotificationResponse> items = new ArrayList<>();
      for (HrNotification n : found) {
        items.add(toResponse(n, userId));
      }
      return new HrAccountNotificationsResponse(items, unread);
    });
  }

  /** Marks one row read for the caller; 404 when it is not one of the caller's rows. */
  public void markRead(String userId, String shopId, String id) {
    HrPermissionGuard.requireContext(userId, shopId);
    Query query = Query.query(new Criteria().andOperator(
        Criteria.where("_id").is(id).and("shopId").is(shopId),
        visibleTo(userId)));
    long matched = mongoTemplate.updateFirst(query,
        new Update().addToSet("readByUserIds", userId), HrNotification.class).getMatchedCount();
    if (matched == 0) {
      throw new ResourceNotFoundException("Notification", "id", id);
    }
  }

  /**
   * Marks one of the account's own USER rows read, without shop context (worker-app R10.1); 404 for
   * any other row, including approver rows and other people's rows.
   */
  public void markRead(String userId, String id) {
    requireUser(userId);
    Query query = Query.query(Criteria.where("_id").is(id)
        .and("audience").is(NotificationAudience.USER)
        .and("recipientUserId").is(userId));
    long matched = mongoTemplate.updateFirst(query,
        new Update().addToSet("readByUserIds", userId), HrNotification.class).getMatchedCount();
    if (matched == 0) {
      throw new ResourceNotFoundException("Notification", "id", id);
    }
  }

  /**
   * Marks every one of the account's own USER rows read, across shops and without shop context
   * (team-app-fixes R2.3, R12.1); approver rows are not the account's own and stay as they are.
   * Returns how many changed.
   */
  public long markAllReadForAccount(String userId) {
    requireUser(userId);
    return mongoTemplate.updateMulti(Query.query(ownRows(userId, false)),
        new Update().addToSet("readByUserIds", userId), HrNotification.class).getModifiedCount();
  }

  /**
   * {@link #markRead(String, String)} for an owner or manager in the Team app (team-app-manager
   * R6.2): also accepts an APPROVERS row of {@code shopId} of a type in {@code approverTypes}, the
   * rows {@link #listForAccount(String, int, String, Set)} shows; 404 for any other row. The read
   * mark is the same {@code readByUserIds} entry the web bell sets, so it clears there too.
   */
  public void markRead(String userId, String id, String shopId,
      Set<HrNotificationType> approverTypes) {
    if (shopId == null || approverTypes == null || approverTypes.isEmpty()) {
      markRead(userId, id);
      return;
    }
    requireUser(userId);
    Query query = Query.query(new Criteria().andOperator(Criteria.where("_id").is(id),
        new Criteria().orOperator(
            Criteria.where("audience").is(NotificationAudience.USER)
                .and("recipientUserId").is(userId),
            approverRows(shopId, approverTypes))));
    long matched = mongoTemplate.updateFirst(query,
        new Update().addToSet("readByUserIds", userId), HrNotification.class).getMatchedCount();
    if (matched == 0) {
      throw new ResourceNotFoundException("Notification", "id", id);
    }
  }

  /**
   * {@link #markAllReadForAccount(String)} for an owner or manager in the Team app
   * (team-app-manager R6.2): the account's own unread rows and the unread approver rows the bell
   * shows them, in one write. Returns how many changed.
   */
  public long markAllReadForAccount(String userId, String shopId,
      Set<HrNotificationType> approverTypes) {
    if (shopId == null || approverTypes == null || approverTypes.isEmpty()) {
      return markAllReadForAccount(userId);
    }
    requireUser(userId);
    return mongoTemplate.updateMulti(
        Query.query(ownAndApproverRows(userId, shopId, approverTypes, false)),
        new Update().addToSet("readByUserIds", userId), HrNotification.class).getModifiedCount();
  }

  /** Marks every row of the caller read; returns how many changed. */
  public long markAllRead(String userId, String shopId) {
    HrPermissionGuard.requireContext(userId, shopId);
    Query query = Query.query(new Criteria().andOperator(
        Criteria.where("shopId").is(shopId).and("readByUserIds").ne(userId),
        visibleTo(userId)));
    return mongoTemplate.updateMulti(query, new Update().addToSet("readByUserIds", userId),
        HrNotification.class).getModifiedCount();
  }

  /**
   * Rows a caller may touch: their own USER rows and approver rows. Marking an approver row read
   * without the permission that shows it is harmless (it is never shown to them), and avoids a
   * permission read.
   */
  private static Criteria visibleTo(String userId) {
    return new Criteria().orOperator(
        Criteria.where("audience").is(NotificationAudience.USER).and("recipientUserId")
            .is(userId),
        Criteria.where("audience").is(NotificationAudience.APPROVERS));
  }

  /** The account's own rows, read or unread (`readByUserIds` absent or null counts as unread). */
  private static Criteria ownRows(String userId, boolean read) {
    Criteria own = Criteria.where("recipientUserId").is(userId)
        .and("audience").is(NotificationAudience.USER);
    return read ? own.and("readByUserIds").is(userId) : own.and("readByUserIds").ne(userId);
  }

  /** The shop's APPROVERS rows of the given types: the web bell's approver branch. */
  private static Criteria approverRows(String shopId, Set<HrNotificationType> approverTypes) {
    return Criteria.where("shopId").is(shopId).and("audience").is(NotificationAudience.APPROVERS)
        .and("type").in(approverTypes);
  }

  /** {@link #ownRows} or the shop's approver rows of the types, read or unread by the account. */
  private static Criteria ownAndApproverRows(String userId, String shopId,
      Set<HrNotificationType> approverTypes, boolean read) {
    Criteria approvers = approverRows(shopId, approverTypes);
    approvers = read ? approvers.and("readByUserIds").is(userId)
        : approvers.and("readByUserIds").ne(userId);
    return new Criteria().orOperator(ownRows(userId, read), approvers);
  }

  private static Query page(Criteria criteria, int size) {
    Query query = Query.query(criteria)
        .with(Sort.by(Sort.Direction.DESC, "createdAt"))
        .limit(size);
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    return query;
  }

  private static void requireUser(String userId) {
    if (!StringUtils.hasText(userId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated");
    }
  }

  private static HrNotificationResponse toResponse(HrNotification n, String userId) {
    return new HrNotificationResponse(n.getId(), n.getType(), n.getLeaveRequestId(),
        n.getJoinRequestId(), n.getText(), n.getCreatedAt(),
        n.getReadByUserIds() != null && n.getReadByUserIds().contains(userId),
        n.getAttendanceRequestId(), n.getNoticeId(), n.getProfileChangeRequestId());
  }

  private static Instant later(Instant a, Instant b) {
    if (b == null) {
      return a;
    }
    return a == null || b.isAfter(a) ? b : a;
  }

  private static HrNotification row(String shopId, NotificationAudience audience,
      String recipientUserId, HrNotificationType type, String leaveRequestId,
      String joinRequestId, String text) {
    HrNotification n = new HrNotification();
    n.setShopId(shopId);
    n.setAudience(audience);
    n.setRecipientUserId(recipientUserId);
    n.setType(type);
    n.setLeaveRequestId(leaveRequestId);
    n.setJoinRequestId(joinRequestId);
    n.setText(text);
    n.setReadByUserIds(new ArrayList<>());
    n.setCreatedAt(Instant.now());
    return n;
  }

  private void insert(HrNotification n) {
    try {
      mongoTemplate.insert(n);
      signal(n.getShopId());
    } catch (RuntimeException e) {
      // text deliberately not logged (it names the employee)
      log.error("[hr-notification] could not write {} for request {}: {}", n.getType(),
          n.getJoinRequestId() != null ? n.getJoinRequestId() : n.getLeaveRequestId(),
          e.getMessage());
    }
  }

  /**
   * Tells the shop's open web tabs to re-fetch their bell (no content travels, see {@link
   * ShopSignals}). Inside a transaction it waits for the commit, so a rolled-back row is never
   * announced. Account rows (no shop) have no web bell to wake.
   */
  private void signal(String shopId) {
    if (shopSignals == null || shopId == null) {
      return;
    }
    MongoTx.afterCommit(() -> shopSignals.signal(shopId, ShopSignals.HR_NOTIFICATIONS_CHANGED));
  }
}
