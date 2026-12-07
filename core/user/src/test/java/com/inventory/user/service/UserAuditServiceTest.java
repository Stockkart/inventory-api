package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.api.port.HrEmployeeDirectoryPort;
import com.inventory.user.api.port.HrEmployeeDirectoryPort.LinkedEmployee;
import com.inventory.user.api.port.HrEmployeeDirectoryPort.ShopUserKey;
import com.inventory.user.api.port.ShopDirectoryPort;
import com.inventory.user.api.port.ShopDirectoryPort.ShopSummary;
import com.inventory.user.domain.model.Invitation;
import com.inventory.user.domain.model.JoinRequest;
import com.inventory.user.domain.model.JoinRequestStatus;
import com.inventory.user.domain.model.MemberPermissions;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.domain.model.UserShopMembership;
import com.inventory.user.domain.model.UserToken;
import com.inventory.user.domain.repository.InvitationRepository;
import com.inventory.user.domain.repository.JoinRequestRepository;
import com.inventory.user.domain.repository.UserShopMembershipRepository;
import com.inventory.user.rest.dto.response.AuditUserDetailResponse;
import com.inventory.user.rest.dto.response.AuditUserRow;
import com.inventory.user.rest.dto.response.AuditUsersPageResponse;
import com.inventory.user.validation.UserAuditQueryValidator;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

@ExtendWith(MockitoExtension.class)
class UserAuditServiceTest {

  @Mock private MongoTemplate mongoTemplate;
  @Mock private UserShopMembershipRepository membershipRepository;
  @Mock private InvitationRepository invitationRepository;
  @Mock private JoinRequestRepository joinRequestRepository;
  @Mock private ShopDirectoryPort shopDirectoryPort;
  @Mock private HrEmployeeDirectoryPort hrEmployeeDirectoryPort;
  @Spy private UserAuditQueryValidator validator = new UserAuditQueryValidator();

  @InjectMocks private UserAuditService service;

  private final List<UserAccount> users = new ArrayList<>();
  private final List<UserShopMembership> memberships = new ArrayList<>();

  @BeforeEach
  void setUp() {
    lenient().when(mongoTemplate.find(any(Query.class), eq(UserAccount.class)))
        .thenAnswer(i -> new ArrayList<>(users));
    lenient().when(membershipRepository.findByUserIdIn(any()))
        .thenAnswer(i -> memberships);
    lenient().when(shopDirectoryPort.shops(any())).thenReturn(Map.of(
        "S1", new ShopSummary("S1", "Alpha Store", "APPROVED", true),
        "S2", new ShopSummary("S2", "Beta Store", "APPROVED", true)));
    lenient().when(hrEmployeeDirectoryPort.linkedEmployees(any())).thenReturn(Map.of());
  }

  private UserAccount user(String id, String name, UserRole role, String shopId, long createdSec) {
    UserAccount u = new UserAccount();
    u.setUserId(id);
    u.setName(name);
    u.setRole(role);
    u.setShopId(shopId);
    u.setActive(true);
    u.setCreatedAt(Instant.ofEpochSecond(createdSec));
    users.add(u);
    return u;
  }

  private UserShopMembership member(String userId, String shopId, UserRole role, String relationship,
      boolean active) {
    UserShopMembership m = new UserShopMembership();
    m.setMembershipId(userId + "-" + shopId);
    m.setUserId(userId);
    m.setShopId(shopId);
    m.setRole(role);
    m.setRelationship(relationship);
    m.setActive(active);
    m.setJoinedAt(Instant.ofEpochSecond(100));
    memberships.add(m);
    return m;
  }

  private AuditUsersPageResponse list(String q, String role, String shopId, Boolean active, String membership,
      Boolean multiShop) {
    return service.list(q, role, shopId, active, membership, multiShop, null, null, null);
  }

  @Test
  void superUserCountedFromUsersRole() {
    user("U1", "Root", UserRole.SUPER_USER, null, 1);

    AuditUsersPageResponse page = list(null, null, null, null, null, null);

    assertThat(page.getSummary().getByRole().get(UserRole.SUPER_USER)).isEqualTo(1);
    assertThat(page.getSummary().getTotalUsers()).isEqualTo(1);
    assertThat(page.getSummary().getUsersWithoutShop()).isEqualTo(1);
  }

  @Test
  void shopRolesCountedFromActiveMemberships() {
    user("U1", "A", UserRole.CASHIER, "S1", 1);
    user("U2", "B", UserRole.OWNER, "S1", 2);
    member("U1", "S1", UserRole.CASHIER, "INVITED", true);
    member("U1", "S2", UserRole.CASHIER, "INVITED", true);
    member("U1", "S3", UserRole.MANAGER, "INVITED", false);
    member("U2", "S1", UserRole.OWNER, "OWNER", true);
    when(invitationRepository.countByStatus("PENDING")).thenReturn(4L);

    var summary = list(null, null, null, null, null, null).getSummary();

    assertThat(summary.getByRole().get(UserRole.CASHIER)).isEqualTo(1);
    assertThat(summary.getByRole().get(UserRole.MANAGER)).isEqualTo(0);
    assertThat(summary.getByRole().get(UserRole.OWNER)).isEqualTo(1);
    assertThat(summary.getByRole()).containsKeys(UserRole.values());
    assertThat(summary.getOwners()).isEqualTo(1);
    assertThat(summary.getMultiShopUsers()).isEqualTo(1);
    assertThat(summary.getPendingInvites()).isEqualTo(4);
  }

  @Test
  void endedMembershipListedWithEndedAt() {
    user("U1", "A", UserRole.WORKER, "S1", 1);
    UserShopMembership ended = member("U1", "S1", UserRole.WORKER, "INVITED", false);
    ended.setEndedAt(Instant.ofEpochSecond(500));

    AuditUserRow row = list(null, null, null, null, null, null).getEntries().get(0);

    assertThat(row.getShops()).hasSize(1);
    assertThat(row.getShops().get(0).isActive()).isFalse();
    assertThat(row.getShops().get(0).getEndedAt()).isEqualTo(Instant.ofEpochSecond(500));
    assertThat(row.getShops().get(0).getShopName()).isEqualTo("Alpha Store");
    assertThat(row.isLegacyOnly()).isFalse();
  }

  @Test
  void legacyOnlyUserBuiltFromUsersShopId() {
    user("U1", "Old", UserRole.MANAGER, "S2", 1);

    AuditUserRow row = list(null, null, null, null, null, null).getEntries().get(0);

    assertThat(row.isLegacyOnly()).isTrue();
    assertThat(row.getShops()).hasSize(1);
    assertThat(row.getShops().get(0).getShopId()).isEqualTo("S2");
    assertThat(row.getShops().get(0).getRole()).isEqualTo(UserRole.MANAGER);
    assertThat(row.getShops().get(0).getShopName()).isEqualTo("Beta Store");
    assertThat(list(null, "MANAGER", null, null, null, null).getEntries()).hasSize(1);
    assertThat(list(null, null, "S2", null, null, null).getEntries()).hasSize(1);
  }

  @Test
  void hrDesignationFilledFromPort() {
    user("U1", "A", UserRole.CASHIER, "S1", 1);
    UserShopMembership m = member("U1", "S1", UserRole.CASHIER, "INVITED", true);
    m.setPermissions(new MemberPermissions());
    when(hrEmployeeDirectoryPort.linkedEmployees(any())).thenReturn(
        Map.of(new ShopUserKey("S1", "U1"), new LinkedEmployee("E-001", "Billing Clerk")));

    var shop = list(null, null, null, null, null, null).getEntries().get(0).getShops().get(0);

    assertThat(shop.getHrDesignation()).isEqualTo("Billing Clerk");
    assertThat(shop.getHrEmployeeCode()).isEqualTo("E-001");
    assertThat(shop.isCustomPermissions()).isTrue();
  }

  @Test
  void filterMultiShop() {
    user("U1", "A", UserRole.CASHIER, "S1", 1);
    user("U2", "B", UserRole.CASHIER, "S1", 2);
    member("U1", "S1", UserRole.CASHIER, "INVITED", true);
    member("U1", "S2", UserRole.CASHIER, "INVITED", true);
    member("U2", "S1", UserRole.CASHIER, "INVITED", true);

    assertThat(list(null, null, null, null, null, true).getEntries()).extracting(AuditUserRow::getUserId)
        .containsExactly("U1");
    assertThat(list(null, null, null, null, null, false).getEntries()).extracting(AuditUserRow::getUserId)
        .containsExactly("U2");
  }

  @Test
  void filtersByMembershipQActiveAndShop() {
    user("U1", "Asha", UserRole.OWNER, "S1", 1).setEmail("asha@x.in");
    user("U2", "Bala", UserRole.CASHIER, "S1", 2).setActive(false);
    user("U3", "Chitra", UserRole.OWNER, null, 3);
    member("U1", "S1", UserRole.OWNER, "OWNER", true);
    member("U2", "S1", UserRole.CASHIER, "INVITED", true);
    UserShopMembership ended = member("U3", "S2", UserRole.CASHIER, "INVITED", false);
    ended.setEndedAt(Instant.ofEpochSecond(5));

    assertThat(ids(list(null, null, null, null, "OWNER", null))).containsExactly("U1");
    assertThat(ids(list(null, null, null, null, "INVITED", null))).containsExactly("U2");
    assertThat(ids(list(null, null, null, null, "NONE", null))).containsExactly("U3");
    assertThat(ids(list("ASHA@X", null, null, null, null, null))).containsExactly("U1");
    assertThat(ids(list(null, null, null, false, null, null))).containsExactly("U2");
    assertThat(ids(list(null, null, "S2", null, null, null))).containsExactly("U3");
    assertThat(ids(list(null, "CASHIER", "S2", null, null, null))).isEmpty();
  }

  @Test
  void sortsByNameCaseInsensitiveAndPages() {
    user("U1", "bala", UserRole.OWNER, null, 1);
    user("U2", "Asha", UserRole.OWNER, null, 2);
    user("U3", "Chitra", UserRole.OWNER, null, 3);

    var byName = service.list(null, null, null, null, null, null, "name", 0, 2);
    assertThat(ids(byName)).containsExactly("U2", "U1");
    assertThat(byName.getTotalItems()).isEqualTo(3);
    assertThat(byName.getTotalPages()).isEqualTo(2);
    assertThat(ids(list(null, null, null, null, null, null))).containsExactly("U3", "U2", "U1");
  }

  @Test
  void unknownEnumsAreRejected() {
    assertThatThrownBy(() -> list(null, "NOPE", null, null, null, null)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> list(null, null, null, null, "NOPE", null)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.list(null, null, null, null, null, null, "bad", null, null))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.list(null, null, null, null, null, null, null, null, 101))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void lastTokenIssuedAtIsNewestTokenCreatedAt() {
    UserAccount u = user("U1", "A", UserRole.OWNER, null, 1);
    u.getTokens().add(new UserToken(null, null, "d1", Instant.ofEpochSecond(10), null));
    u.getTokens().add(new UserToken(null, null, "d2", Instant.ofEpochSecond(30), null));
    user("U2", "B", UserRole.OWNER, null, 0);

    var rows = list(null, null, null, null, null, null).getEntries();

    assertThat(rows.get(0).getLastTokenIssuedAt()).isEqualTo(Instant.ofEpochSecond(30));
    assertThat(rows.get(1).getLastTokenIssuedAt()).isNull();
  }

  @Test
  void worksWithoutDirectoryPorts() {
    ReflectionHelper.clearPorts(service);
    user("U1", "A", UserRole.CASHIER, "S1", 1);
    member("U1", "S1", UserRole.CASHIER, "INVITED", true);

    var shop = list(null, null, null, null, null, null).getEntries().get(0).getShops().get(0);

    assertThat(shop.getShopName()).isNull();
    assertThat(shop.getHrDesignation()).isNull();
  }

  @Test
  void queryProjectionExcludesSecrets() {
    user("U1", "A", UserRole.OWNER, null, 1);
    list(null, null, null, null, null, null);

    ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).find(captor.capture(), eq(UserAccount.class));
    Document fields = captor.getValue().getFieldsObject();
    assertThat(fields.keySet()).contains("password", "passwordResetToken", "passwordResetTokenExpiresAt",
        "tokens.accessToken", "tokens.refreshToken");
    assertThat(fields.values()).containsOnly(0);
    assertThat(fields.keySet()).doesNotContain("tokens.createdAt");
  }

  @Test
  void responseNeverCarriesTokensOrPasswords() throws Exception {
    UserAccount u = user("U1", "A", UserRole.OWNER, "S1", 1);
    u.setPassword("hash");
    u.setPasswordResetToken("reset");
    u.getTokens().add(new UserToken("acc", "ref", "d", Instant.ofEpochSecond(10), null));
    member("U1", "S1", UserRole.OWNER, "OWNER", true);
    when(mongoTemplate.findOne(any(Query.class), eq(UserAccount.class))).thenReturn(u);
    when(invitationRepository.findByInviteeUserId("U1")).thenReturn(List.of());
    when(joinRequestRepository.findByUserId("U1")).thenReturn(List.of());

    AuditUserDetailResponse detail = service.detail("U1");

    ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    String json = mapper.writeValueAsString(detail);
    JsonNode tree = mapper.readTree(json);
    for (String key : List.of("password", "tokens", "accessToken", "refreshToken", "passwordResetToken")) {
      assertThat(tree.findValue(key)).as(key).isNull();
    }
    assertThat(json).doesNotContain("hash", "reset", "acc\"", "ref\"");
    assertThat(tree.get("user").get("lastTokenIssuedAt")).isNotNull();

    ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);
    verify(mongoTemplate).findOne(captor.capture(), eq(UserAccount.class));
    assertThat(captor.getValue().getFieldsObject().keySet()).contains("password", "passwordResetToken",
        "tokens.accessToken", "tokens.refreshToken");
  }

  @Test
  void detailKeepsOnlyPendingInvitationsAndJoinRequestsDeduped() {
    UserAccount u = user("U1", "A", UserRole.OWNER, null, 1);
    u.setEmail("a@x.in");
    when(mongoTemplate.findOne(any(Query.class), eq(UserAccount.class))).thenReturn(u);
    Invitation byId = invite("I1", "PENDING");
    Invitation done = invite("I2", "ACCEPTED");
    Invitation byEmailOnly = invite("I3", "PENDING");
    when(invitationRepository.findByInviteeUserId("U1")).thenReturn(List.of(byId, done));
    when(invitationRepository.findByInviteeEmail("a@x.in")).thenReturn(List.of(byId, byEmailOnly));
    JoinRequest pending = new JoinRequest();
    pending.setRequestId("J1");
    pending.setStatus(JoinRequestStatus.PENDING);
    JoinRequest rejected = new JoinRequest();
    rejected.setRequestId("J2");
    rejected.setStatus(JoinRequestStatus.REJECTED);
    when(joinRequestRepository.findByUserId("U1")).thenReturn(List.of(pending, rejected));

    AuditUserDetailResponse detail = service.detail("U1");

    assertThat(detail.getPendingInvitations()).extracting("invitationId").containsExactly("I1", "I3");
    assertThat(detail.getPendingJoinRequests()).extracting("requestId").containsExactly("J1");
  }

  @Test
  void membershipNoneAndWithoutShopTileAgreeAndExcludeLegacyOnly() {
    user("U1", "Legacy", UserRole.MANAGER, "S1", 1);
    user("U2", "Plain", UserRole.OWNER, null, 2);

    AuditUsersPageResponse none = list(null, null, null, null, "NONE", null);

    assertThat(ids(none)).containsExactly("U2");
    assertThat(none.getSummary().getUsersWithoutShop()).isEqualTo(1);
  }

  @Test
  void detailFindsInvitationByNormalisedAccountEmail() {
    UserAccount u = user("U1", "A", UserRole.OWNER, null, 1);
    u.setEmail("  Owner@Shop.COM ");
    when(mongoTemplate.findOne(any(Query.class), eq(UserAccount.class))).thenReturn(u);
    when(invitationRepository.findByInviteeEmail("owner@shop.com")).thenReturn(List.of(invite("I1", "PENDING")));

    AuditUserDetailResponse detail = service.detail("U1");

    assertThat(detail.getPendingInvitations()).extracting("invitationId").containsExactly("I1");
  }

  @Test
  void detailSkipsEmailLookupForBlankEmail() {
    UserAccount u = user("U1", "A", UserRole.OWNER, null, 1);
    u.setEmail("   ");
    when(mongoTemplate.findOne(any(Query.class), eq(UserAccount.class))).thenReturn(u);

    service.detail("U1");

    verify(invitationRepository, never()).findByInviteeEmail(any());
  }

  @Test
  void unknownUserIs404() {
    when(mongoTemplate.findOne(any(Query.class), eq(UserAccount.class))).thenReturn(null);

    assertThatThrownBy(() -> service.detail("NOPE")).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void csvWritesShopCellWithDesignationAndEnded() {
    user("U1", "=Evil", UserRole.CASHIER, "S1", 1).setPhone("9812345612");
    member("U1", "S1", UserRole.CASHIER, "INVITED", true);
    UserShopMembership ended = member("U1", "S2", UserRole.WORKER, "INVITED", false);
    ended.setEndedAt(Instant.parse("2026-11-03T00:00:00Z"));
    when(hrEmployeeDirectoryPort.linkedEmployees(any())).thenReturn(
        Map.of(new ShopUserKey("S1", "U1"), new LinkedEmployee("E-001", "Billing Clerk")));

    String csv = new String(service.csv(null, null, null, null, null, null, null), StandardCharsets.UTF_8);

    assertThat(csv).contains("User ID,Name,Phone,Email,Active");
    assertThat(csv).contains("'=Evil", "9812345612");
    assertThat(csv).contains("Alpha Store (CASHIER · Billing Clerk, E-001); Beta Store (WORKER) (ended 03 Nov 2026)");
    verify(shopDirectoryPort).shops(any());
  }

  private static Invitation invite(String id, String status) {
    Invitation i = new Invitation();
    i.setInvitationId(id);
    i.setStatus(status);
    return i;
  }

  private static List<String> ids(AuditUsersPageResponse page) {
    return page.getEntries().stream().map(AuditUserRow::getUserId).toList();
  }
}
