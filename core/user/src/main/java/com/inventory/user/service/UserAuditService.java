package com.inventory.user.service;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.util.CsvWriter;
import com.inventory.common.util.Emails;
import com.inventory.user.api.port.HrEmployeeDirectoryPort;
import com.inventory.user.api.port.HrEmployeeDirectoryPort.LinkedEmployee;
import com.inventory.user.api.port.HrEmployeeDirectoryPort.ShopUserKey;
import com.inventory.user.api.port.ShopDirectoryPort;
import com.inventory.user.api.port.ShopDirectoryPort.ShopSummary;
import com.inventory.user.domain.model.Invitation;
import com.inventory.user.domain.model.InvitationStatus;
import com.inventory.user.domain.model.JoinRequest;
import com.inventory.user.domain.model.JoinRequestStatus;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.domain.model.UserShopMembership;
import com.inventory.user.domain.repository.InvitationRepository;
import com.inventory.user.domain.repository.JoinRequestRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
import com.inventory.user.rest.dto.response.AuditUserDetailResponse;
import com.inventory.user.rest.dto.response.AuditUserRow;
import com.inventory.user.rest.dto.response.AuditUsersPageResponse;
import com.inventory.user.rest.dto.response.AuditUsersSummary;
import com.inventory.user.rest.dto.response.InvitationDto;
import com.inventory.user.rest.dto.response.JoinRequestDto;
import com.inventory.user.service.UserAuditRows.Entry;
import com.inventory.user.validation.UserAuditQueryValidator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Admin audit of every user account with roles, shop memberships and HR designation. The account
 * count is small, so the list reads every account (without passwords and tokens) and every
 * membership once, then filters, sorts and pages here; the summary counts all users.
 */
@Service
public class UserAuditService {

  /** Most rows a CSV export holds; beyond it the first rows in sort order are written. */
  static final int CSV_MAX_ROWS = 5000;

  /** Fields never read from {@code users}; {@code tokens.createdAt} stays for the last sign-in. */
  private static final List<String> SECRET_FIELDS = List.of("password", "passwordResetToken",
      "passwordResetTokenExpiresAt", "tokens.accessToken", "tokens.refreshToken");

  @Autowired
  private UserAuditQueryValidator validator;

  @Autowired
  private MongoTemplate mongoTemplate;

  @Autowired
  private UserShopMembershipRepository membershipRepository;

  @Autowired
  private InvitationRepository invitationRepository;

  @Autowired
  private JoinRequestRepository joinRequestRepository;

  /** Owned by the product module; absent while it has not wired it, then shop names stay null. */
  @Autowired(required = false)
  private ShopDirectoryPort shopDirectoryPort;

  /** Owned by HR; absent while it has not wired it, then designations stay null. */
  @Autowired(required = false)
  private HrEmployeeDirectoryPort hrEmployeeDirectoryPort;

  /** Validates the raw request parameters, then lists. */
  public AuditUsersPageResponse list(String query, String role, String shopId, Boolean active, String membership,
      Boolean multiShop, String sort, Integer page, Integer size) {
    return list(validator.users(query, role, shopId, active, membership, multiShop, sort, page, size));
  }

  /** Validates the raw request parameters (no paging), then writes the CSV. */
  public byte[] csv(String query, String role, String shopId, Boolean active, String membership,
      Boolean multiShop, String sort) {
    return csv(validator.users(query, role, shopId, active, membership, multiShop, sort, null, null));
  }

  public AuditUsersPageResponse list(UserAuditQuery q) {
    List<Entry> all = loadEntries();
    List<Entry> matching = filterAndSort(all, q);
    int total = matching.size();
    int from = (int) Math.min((long) q.page() * q.size(), total);
    List<Entry> page = matching.subList(from, Math.min(from + q.size(), total));
    return AuditUsersPageResponse.builder()
        .entries(rows(page))
        .page(q.page())
        .size(q.size())
        .totalItems(total)
        .totalPages((int) Math.ceil(total / (double) q.size()))
        .summary(summary(all))
        .build();
  }

  /** Same filters and sort as {@link #list}, no paging, at most {@value #CSV_MAX_ROWS} rows. */
  public byte[] csv(UserAuditQuery q) {
    List<Entry> matching = filterAndSort(loadEntries(), q);
    if (matching.size() > CSV_MAX_ROWS) {
      matching = matching.subList(0, CSV_MAX_ROWS);
    }
    CsvWriter csv = new CsvWriter(UserAuditRows.CSV_HEADERS);
    for (AuditUserRow row : rows(matching)) {
      UserAuditRows.csvRow(csv, row);
    }
    return csv.toBytes();
  }

  /** One user with pending invitations and join requests; 404 when no account has the id. */
  public AuditUserDetailResponse detail(String userId) {
    Query query = Query.query(Criteria.where("_id").is(userId));
    withoutSecrets(query);
    UserAccount user = mongoTemplate.findOne(query, UserAccount.class);
    if (user == null) {
      throw new ResourceNotFoundException("User", "id", userId);
    }
    Entry entry = new Entry(user, membershipRepository.findByUserIdIn(List.of(userId)));
    return AuditUserDetailResponse.builder()
        .user(rows(List.of(entry)).get(0))
        .pendingInvitations(pendingInvitations(user))
        .pendingJoinRequests(pendingJoinRequests(userId))
        .build();
  }

  private List<InvitationDto> pendingInvitations(UserAccount user) {
    Map<String, Invitation> byId = new LinkedHashMap<>();
    addAll(byId, invitationRepository.findByInviteeUserId(user.getUserId()));
    if (StringUtils.hasText(user.getEmail())) {
      // Invitations store inviteeEmail trimmed and lower-cased (InvitationService), so look it up the same way.
      addAll(byId, invitationRepository.findByInviteeEmail(Emails.normalise(user.getEmail())));
    }
    List<InvitationDto> out = new ArrayList<>();
    for (Invitation i : byId.values()) {
      if (InvitationStatus.PENDING.name().equals(i.getStatus())) {
        InvitationDto dto = new InvitationDto();
        dto.setInvitationId(i.getInvitationId());
        dto.setShopId(i.getShopId());
        dto.setShopName(i.getShopName());
        dto.setInviterUserId(i.getInviterUserId());
        dto.setInviteeUserId(i.getInviteeUserId());
        dto.setInviteeEmail(i.getInviteeEmail());
        dto.setRole(i.getRole());
        dto.setStatus(i.getStatus());
        dto.setCreatedAt(i.getCreatedAt());
        dto.setExpiresAt(i.getExpiresAt());
        out.add(dto);
      }
    }
    return out;
  }

  private static void addAll(Map<String, Invitation> byId, List<Invitation> invitations) {
    for (Invitation i : invitations) {
      byId.putIfAbsent(i.getInvitationId(), i);
    }
  }

  private List<JoinRequestDto> pendingJoinRequests(String userId) {
    List<JoinRequestDto> out = new ArrayList<>();
    for (JoinRequest r : joinRequestRepository.findByUserId(userId)) {
      if (r.getStatus() == JoinRequestStatus.PENDING) {
        out.add(new JoinRequestDto(r.getRequestId(), r.getShopId(), r.getShopName(), r.getUserId(),
            r.getUserEmail(), r.getUserName(), r.getRequestedRole(), r.getStatus().name(), r.getMessage(),
            r.getCreatedAt(), r.getReviewedAt(), r.getReviewedBy()));
      }
    }
    return out;
  }

  /** Every account without secrets, each with all of its memberships. */
  private List<Entry> loadEntries() {
    Query query = new Query();
    withoutSecrets(query);
    List<UserAccount> users = mongoTemplate.find(query, UserAccount.class);
    Map<String, List<UserShopMembership>> byUser = new HashMap<>();
    if (!users.isEmpty()) {
      List<String> ids = users.stream().map(UserAccount::getUserId).toList();
      for (UserShopMembership m : membershipRepository.findByUserIdIn(ids)) {
        byUser.computeIfAbsent(m.getUserId(), k -> new ArrayList<>()).add(m);
      }
    }
    List<Entry> entries = new ArrayList<>(users.size());
    for (UserAccount u : users) {
      entries.add(new Entry(u, byUser.getOrDefault(u.getUserId(), List.of())));
    }
    return entries;
  }

  private static void withoutSecrets(Query query) {
    for (String field : SECRET_FIELDS) {
      query.fields().exclude(field);
    }
  }

  /** Rows of the given entries with one shop-directory call and one HR call for all of them. */
  private List<AuditUserRow> rows(List<Entry> entries) {
    List<String> shopIds = UserAuditRows.shopIds(entries);
    Map<String, ShopSummary> shops =
        shopDirectoryPort == null || shopIds.isEmpty() ? Map.of() : shopDirectoryPort.shops(shopIds);
    Map<ShopUserKey, LinkedEmployee> hr = hrEmployeeDirectoryPort == null || shopIds.isEmpty()
        ? Map.of() : hrEmployeeDirectoryPort.linkedEmployees(shopIds);
    List<AuditUserRow> rows = new ArrayList<>(entries.size());
    for (Entry e : entries) {
      rows.add(UserAuditRows.build(e, shops, hr));
    }
    return rows;
  }

  private static List<Entry> filterAndSort(List<Entry> all, UserAuditQuery q) {
    List<Entry> out = new ArrayList<>();
    for (Entry e : all) {
      if (matches(e, q)) {
        out.add(e);
      }
    }
    Comparator<Entry> byId = Comparator.comparing(e -> e.user().getUserId(),
        Comparator.nullsLast(Comparator.<String>naturalOrder()));
    Comparator<Entry> order = q.sort() == UserAuditQuery.Sort.NAME
        ? Comparator.<Entry, String>comparing(e -> e.user().getName(),
            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)).thenComparing(byId)
        : Comparator.<Entry, Instant>comparing(e -> e.user().getCreatedAt(),
            Comparator.nullsLast(Comparator.<Instant>reverseOrder())).thenComparing(byId);
    out.sort(order);
    return out;
  }

  private static boolean matches(Entry e, UserAuditQuery q) {
    UserAccount u = e.user();
    if (q.active() != null && u.isActive() != q.active()) {
      return false;
    }
    if (q.query() != null && !textMatches(u, q.query())) {
      return false;
    }
    if (q.role() != null && !roles(e).contains(q.role())) {
      return false;
    }
    if (q.shopId() != null && !inShop(e, q.shopId())) {
      return false;
    }
    if (q.multiShop() != null && (e.active().size() > 1) != q.multiShop()) {
      return false;
    }
    return q.membership() == null || membershipMatches(e, q.membership());
  }

  private static boolean textMatches(UserAccount u, String query) {
    String needle = query.toLowerCase(Locale.ROOT);
    for (String field : new String[] {u.getName(), u.getPhone(), u.getEmail(), u.getUserId()}) {
      if (field != null && field.toLowerCase(Locale.ROOT).contains(needle)) {
        return true;
      }
    }
    return false;
  }

  private static boolean inShop(Entry e, String shopId) {
    for (UserShopMembership m : e.memberships()) {
      if (shopId.equals(m.getShopId())) {
        return true;
      }
    }
    return e.legacyOnly() && shopId.equals(e.user().getShopId());
  }

  /** No active membership and no legacy shop on the account: the one rule behind NONE and the "without shop" tile. */
  private static boolean hasNoShop(Entry e) {
    return e.active().isEmpty() && !e.legacyOnly();
  }

  private static boolean membershipMatches(Entry e, UserAuditQuery.Membership kind) {
    boolean owner = e.active().stream().anyMatch(m -> "OWNER".equals(m.getRelationship()));
    return switch (kind) {
      case OWNER -> owner;
      case INVITED -> !owner && e.active().stream().anyMatch(m -> "INVITED".equals(m.getRelationship()));
      case NONE -> hasNoShop(e);
    };
  }

  /** Roles a user holds: active membership roles, plus the account's own role for SUPER_USER and legacy accounts. */
  private static Set<UserRole> roles(Entry e) {
    Set<UserRole> roles = EnumSet.noneOf(UserRole.class);
    for (UserShopMembership m : e.active()) {
      if (m.getRole() != null) {
        roles.add(m.getRole());
      }
    }
    UserRole own = e.user().getRole();
    if (own != null && (own.isPlatformRole() || e.legacyOnly())) {
      roles.add(own);
    }
    return roles;
  }

  private AuditUsersSummary summary(List<Entry> all) {
    Map<UserRole, Long> byRole = new EnumMap<>(UserRole.class);
    for (UserRole r : UserRole.values()) {
      byRole.put(r, 0L);
    }
    long active = 0;
    long owners = 0;
    long multiShop = 0;
    long withoutShop = 0;
    for (Entry e : all) {
      active += e.user().isActive() ? 1 : 0;
      for (UserRole r : roles(e)) {
        byRole.merge(r, 1L, Long::sum);
      }
      owners += membershipMatches(e, UserAuditQuery.Membership.OWNER) ? 1 : 0;
      multiShop += e.active().size() > 1 ? 1 : 0;
      withoutShop += hasNoShop(e) ? 1 : 0;
    }
    return AuditUsersSummary.builder()
        .totalUsers(all.size())
        .active(active)
        .inactive(all.size() - active)
        .byRole(byRole)
        .owners(owners)
        .multiShopUsers(multiShop)
        .usersWithoutShop(withoutShop)
        .pendingInvites(invitationRepository.countByStatus(InvitationStatus.PENDING.name()))
        .build();
  }
}
