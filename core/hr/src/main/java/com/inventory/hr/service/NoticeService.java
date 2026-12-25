package com.inventory.hr.service;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrNotice;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.NoticeAudience;
import com.inventory.hr.domain.model.enums.NoticeStatus;
import com.inventory.hr.domain.repository.HrNoticeRepository;
import com.inventory.hr.rest.dto.request.CreateNoticeRequest;
import com.inventory.hr.rest.dto.response.NoticeRecipientResponse;
import com.inventory.hr.rest.dto.response.NoticeResponse;
import com.inventory.hr.rest.dto.response.NoticesPageResponse;
import com.inventory.hr.rest.dto.response.WorkerNoticeResponse;
import com.inventory.hr.utils.constants.HrMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Notices (team-app-requests-notices R3): the owner, or a role with SEND_NOTICES, writes a notice
 * on the web for everyone in the shop or for chosen employees; the recipients read it in the
 * Stockkart Team app. The web lists sent notices with how many read each one, shows who read it,
 * and can withdraw it (it leaves the app and its banner goes).
 *
 * <p>Recipients are fixed when the notice is sent and are always ACTIVE employees linked to a
 * login: for EVERYONE every such employee at that moment, for CHOSEN the ones picked (an employee
 * without a login cannot read it, so picking one is refused). The sender is never a recipient.
 * Each recipient gets one NOTICE row in {@code hr_notifications}, which the app shows as a Home
 * banner. Push to the phone is phase 3 part 2.
 */
@Service
public class NoticeService {

  static final int MAX_TITLE = 80;
  static final int MAX_BODY = 1000;
  static final int MAX_PAGE_SIZE = 50;
  /** Notices the app lists: the newest 50 still active. */
  static final int WORKER_LIST_SIZE = 50;

  @Autowired private HrNoticeRepository noticeRepository;

  @Autowired private HrPermissionGuard guard;

  @Autowired private HrUserNames userNames;

  @Autowired private HrNotificationService notificationService;

  @Autowired private WorkerPairingService workerPairingService;

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private MetricsWrapper metrics;

  private Clock clock = Clock.systemUTC();

  /** Tests pin the clock. */
  void setClock(Clock clock) {
    this.clock = clock;
  }

  // ---- web (SEND_NOTICES) ----------------------------------------------------------------------

  /**
   * {@code GET /hr/notices/recipients}: who a notice can go to, by name: the shop's ACTIVE
   * employees linked to a login, without the caller.
   */
  public List<NoticeRecipientResponse> recipients(String userId, String shopId) {
    guard.require(userId, shopId, HrPermission.SEND_NOTICES);
    return linkedActive(shopId, userId).stream()
        .map(e -> new NoticeRecipientResponse(e.getId(), e.getCode(), e.getName(),
            e.getDesignation(), false))
        .toList();
  }

  /** {@code POST /hr/notices}: sends it now. */
  public NoticeResponse create(String userId, String shopId, CreateNoticeRequest body) {
    guard.require(userId, shopId, HrPermission.SEND_NOTICES);
    if (body == null) {
      throw new ValidationException("Notice details are required");
    }
    String title = required(body.getTitle(), "Write a title");
    if (title.length() > MAX_TITLE) {
      throw new ValidationException("The title may have at most " + MAX_TITLE + " characters");
    }
    String text = required(body.getBody(), "Write the notice");
    if (text.length() > MAX_BODY) {
      throw new ValidationException("The notice may have at most " + MAX_BODY + " characters");
    }
    if (body.getAudience() == null) {
      throw new ValidationException("Choose who gets the notice");
    }
    List<Employee> to = audience(shopId, userId, body.getAudience(), body.getEmployeeIds());

    HrNotice n = new HrNotice();
    n.setShopId(shopId);
    n.setTitle(title);
    n.setBody(text);
    n.setImportant(body.isImportant());
    n.setAudience(body.getAudience());
    for (Employee e : to) {
      n.getRecipients().add(new HrNotice.Recipient(e.getId(), e.getUserId()));
      n.getRecipientUserIds().add(e.getUserId());
    }
    n.setStatus(NoticeStatus.ACTIVE);
    n.setSentByUserId(userId);
    n.setSentByName(userNames.namesOf(List.of(userId)).get(userId));
    n.setCreatedAt(Instant.now(clock));
    HrNotice saved = noticeRepository.insert(n);
    notificationService.notifyNotice(shopId, saved.getRecipientUserIds(), saved.getId(),
        (saved.isImportant() ? "Important: " : "Notice: ") + saved.getTitle());
    count("sent");
    return toResponse(saved, null);
  }

  /** {@code GET /hr/notices?page=&size=}: sent notices, newest first, with read counts. */
  public NoticesPageResponse list(String userId, String shopId, Integer page, Integer size) {
    guard.require(userId, shopId, HrPermission.SEND_NOTICES);
    int p = page == null || page < 0 ? 0 : page;
    int s = size == null || size < 1 ? 20 : Math.min(size, MAX_PAGE_SIZE);
    Criteria c = Criteria.where("shopId").is(shopId);
    Query count = Query.query(c);
    count.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    long total = mongoTemplate.count(count, HrNotice.class);
    Query query = Query.query(c).with(Sort.by(Sort.Direction.DESC, "createdAt"))
        .skip((long) p * s).limit(s);
    query.fields().exclude("recipients");
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    List<NoticeResponse> items = mongoTemplate.find(query, HrNotice.class).stream()
        .map(n -> toResponse(n, null)).toList();
    return new NoticesPageResponse(items, p, s, total);
  }

  /** {@code GET /hr/notices/{id}}: one notice with who it went to and who read it. */
  public NoticeResponse get(String userId, String shopId, String id) {
    guard.require(userId, shopId, HrPermission.SEND_NOTICES);
    HrNotice n = find(shopId, id);
    Map<String, Employee> employees = employeesOf(shopId, n.getRecipients().stream()
        .map(HrNotice.Recipient::getEmployeeId).toList());
    Set<String> read = Set.copyOf(nonNull(n.getReadByUserIds()));
    List<NoticeRecipientResponse> recipients = new ArrayList<>();
    for (HrNotice.Recipient r : n.getRecipients()) {
      Employee e = employees.get(r.getEmployeeId());
      recipients.add(new NoticeRecipientResponse(r.getEmployeeId(), e != null ? e.getCode() : null,
          e != null ? e.getName() : null, e != null ? e.getDesignation() : null,
          read.contains(r.getUserId())));
    }
    // not read yet first, then by name: the list a manager follows up on
    recipients.sort(Comparator.comparing(NoticeRecipientResponse::isRead)
        .thenComparing(r -> r.getName() == null ? "" : r.getName().toLowerCase(Locale.ROOT)));
    return toResponse(n, recipients);
  }

  /**
   * {@code POST /hr/notices/{id}/withdraw}: the notice leaves the app and its banner rows are
   * removed. Withdrawing a withdrawn notice changes nothing.
   */
  public NoticeResponse withdraw(String userId, String shopId, String id) {
    guard.require(userId, shopId, HrPermission.SEND_NOTICES);
    HrNotice done = mongoTemplate.findAndModify(
        Query.query(Criteria.where("shopId").is(shopId).and("_id").is(id).and("status")
            .is(NoticeStatus.ACTIVE)),
        new Update().set("status", NoticeStatus.WITHDRAWN).set("withdrawnAt", Instant.now(clock))
            .set("withdrawnByUserId", userId),
        FindAndModifyOptions.options().returnNew(true), HrNotice.class);
    if (done == null) {
      return toResponse(find(shopId, id), null);
    }
    notificationService.removeNotice(shopId, id);
    count("withdrawn");
    return toResponse(done, null);
  }

  // ---- Stockkart Team app ----------------------------------------------------------------------

  /** {@code GET /hr/worker/notices}: the newest 50 active notices sent to the caller. */
  public List<WorkerNoticeResponse> listOwn(String userId) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    Query query = Query.query(Criteria.where("shopId").is(mine.getShopId())
            .and("recipientUserIds").is(userId).and("status").is(NoticeStatus.ACTIVE))
        .with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(WORKER_LIST_SIZE);
    query.fields().include("title", "body", "important", "sentByName", "createdAt",
        "readByUserIds");
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    return mongoTemplate.find(query, HrNotice.class).stream()
        .map(n -> new WorkerNoticeResponse(n.getId(), n.getTitle(), n.getBody(), n.isImportant(),
            n.getSentByName(), n.getCreatedAt(), nonNull(n.getReadByUserIds()).contains(userId)))
        .toList();
  }

  /**
   * How many of the notices {@link #listOwn} would list the caller has not opened yet
   * (team-app-fixes R12.1): the same newest 50, so the Home badge and the Notices page agree. One
   * read of the notices' {@code readByUserIds}.
   */
  public long unreadOwn(String shopId, String userId) {
    Query query = Query.query(Criteria.where("shopId").is(shopId)
            .and("recipientUserIds").is(userId).and("status").is(NoticeStatus.ACTIVE))
        .with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(WORKER_LIST_SIZE);
    query.fields().include("readByUserIds");
    query.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    return mongoTemplate.find(query, HrNotice.class).stream()
        .filter(n -> !nonNull(n.getReadByUserIds()).contains(userId))
        .count();
  }

  /**
   * {@code POST /hr/worker/notices/{id}/read}: the caller opened it; its banner is read too. 404
   * for a notice that is not the caller's or was withdrawn.
   */
  public void markRead(String userId, String id) {
    Employee mine = workerPairingService.linkedActiveEmployee(userId);
    String shopId = mine.getShopId();
    long matched = mongoTemplate.updateFirst(
        Query.query(Criteria.where("shopId").is(shopId).and("_id").is(id)
            .and("recipientUserIds").is(userId).and("status").is(NoticeStatus.ACTIVE)),
        new Update().addToSet("readByUserIds", userId), HrNotice.class).getMatchedCount();
    if (matched == 0) {
      throw new ResourceNotFoundException("Notice", "id", id);
    }
    notificationService.markNoticeRead(userId, shopId, id);
    count("read");
  }

  // ---- helpers ---------------------------------------------------------------------------------

  /** The recipients: every linked ACTIVE employee, or the chosen ones (each must be one). */
  private List<Employee> audience(String shopId, String senderUserId, NoticeAudience audience,
      List<String> chosenIds) {
    List<Employee> linked = linkedActive(shopId, senderUserId);
    if (audience == NoticeAudience.EVERYONE) {
      if (linked.isEmpty()) {
        throw new ValidationException("Nobody in your shop uses the Stockkart Team app yet");
      }
      return linked;
    }
    Set<String> chosen = new LinkedHashSet<>();
    if (chosenIds != null) {
      chosenIds.stream().filter(StringUtils::hasText).map(String::trim).forEach(chosen::add);
    }
    if (chosen.isEmpty()) {
      throw new ValidationException("Choose at least one employee");
    }
    Map<String, Employee> byId = new HashMap<>();
    linked.forEach(e -> byId.put(e.getId(), e));
    List<Employee> to = new ArrayList<>();
    for (String id : chosen) {
      Employee e = byId.get(id);
      if (e == null) {
        throw new ValidationException(
            "One of the chosen employees cannot get notices: they have left, or have no "
                + "Stockkart Team app account");
      }
      to.add(e);
    }
    return to;
  }

  /** ACTIVE employees of the shop linked to a login other than {@code exceptUserId}, by name. */
  private List<Employee> linkedActive(String shopId, String exceptUserId) {
    Query q = Query.query(Criteria.where("shopId").is(shopId).and("status")
        .is(EmployeeStatus.ACTIVE).and("userId").type(2));
    q.fields().include("code", "name", "designation", "userId");
    q.with(Sort.by(Sort.Direction.ASC, "name"));
    q.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    return mongoTemplate.find(q, Employee.class).stream()
        .filter(e -> !Objects.equals(e.getUserId(), exceptUserId))
        .toList();
  }

  private Map<String, Employee> employeesOf(String shopId, List<String> ids) {
    Map<String, Employee> out = new HashMap<>();
    if (ids.isEmpty()) {
      return out;
    }
    Query q = Query.query(Criteria.where("shopId").is(shopId).and("_id").in(ids));
    q.fields().include("code", "name", "designation");
    q.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
    for (Employee e : mongoTemplate.find(q, Employee.class)) {
      out.put(e.getId(), e);
    }
    return out;
  }

  private HrNotice find(String shopId, String id) {
    return noticeRepository.findByShopIdAndId(shopId, id)
        .orElseThrow(() -> new ResourceNotFoundException("Notice", "id", id));
  }

  static NoticeResponse toResponse(HrNotice n, List<NoticeRecipientResponse> recipients) {
    List<String> to = nonNull(n.getRecipientUserIds());
    Set<String> read = Set.copyOf(nonNull(n.getReadByUserIds()));
    int readCount = (int) to.stream().filter(read::contains).count();
    return new NoticeResponse(n.getId(), n.getTitle(), n.getBody(), n.isImportant(),
        n.getAudience(), n.getStatus(), n.getSentByName(), n.getCreatedAt(), n.getWithdrawnAt(),
        to.size(), readCount, recipients);
  }

  private static <T> List<T> nonNull(List<T> list) {
    return list == null ? List.of() : list;
  }

  private static String required(String s, String message) {
    if (s == null || s.isBlank()) {
      throw new ValidationException(message);
    }
    return s.trim();
  }

  private void count(String result) {
    metrics.increment(HrMetricsConstants.NOTICES_TOTAL, 1, "module", HrMetricsConstants.MODULE,
        "result", result);
  }
}
