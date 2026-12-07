package com.inventory.user.service;

import com.inventory.common.util.CsvWriter;
import com.inventory.user.api.port.HrEmployeeDirectoryPort.LinkedEmployee;
import com.inventory.user.api.port.HrEmployeeDirectoryPort.ShopUserKey;
import com.inventory.user.api.port.ShopDirectoryPort.ShopSummary;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserShopMembership;
import com.inventory.user.domain.model.UserToken;
import com.inventory.user.rest.dto.response.AuditMembershipRow;
import com.inventory.user.rest.dto.response.AuditUserRow;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.util.StringUtils;

/** Builds the audit row and the CSV text of a user from the account, its memberships and the directories. */
final class UserAuditRows {

  static final List<String> CSV_HEADERS = List.of("User ID", "Name", "Phone", "Email", "Active", "Invite accepted",
      "Created at", "Last token issued at", "Shops", "Legacy only");

  private static final DateTimeFormatter ENDED_DATE =
      DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH).withZone(ZoneId.of("Asia/Kolkata"));

  private UserAuditRows() {}

  /** An account with all of its memberships (active and ended). */
  record Entry(UserAccount user, List<UserShopMembership> memberships) {

    List<UserShopMembership> active() {
      return memberships.stream().filter(UserShopMembership::isActive).toList();
    }

    /** No membership rows and an old users.shopId: access comes from the account's own fields. */
    boolean legacyOnly() {
      return memberships.isEmpty() && StringUtils.hasText(user.getShopId());
    }
  }

  static AuditUserRow build(Entry e, Map<String, ShopSummary> shops, Map<ShopUserKey, LinkedEmployee> hr) {
    UserAccount u = e.user();
    List<AuditMembershipRow> rows = new ArrayList<>();
    for (UserShopMembership m : e.memberships()) {
      rows.add(membershipRow(m, shops, hr));
    }
    if (e.legacyOnly()) {
      rows.add(legacyRow(u, shops));
    }
    return AuditUserRow.builder()
        .userId(u.getUserId())
        .name(u.getName())
        .phone(u.getPhone())
        .email(u.getEmail())
        .active(u.isActive())
        .inviteAccepted(u.isInviteAccepted())
        .createdAt(u.getCreatedAt())
        .lastTokenIssuedAt(lastTokenIssuedAt(u))
        .legacyOnly(e.legacyOnly())
        .shops(rows)
        .build();
  }

  private static AuditMembershipRow membershipRow(UserShopMembership m, Map<String, ShopSummary> shops,
      Map<ShopUserKey, LinkedEmployee> hr) {
    ShopSummary shop = shops.get(m.getShopId());
    LinkedEmployee employee = hr.get(new ShopUserKey(m.getShopId(), m.getUserId()));
    return AuditMembershipRow.builder()
        .shopId(m.getShopId())
        .shopName(shop == null ? null : shop.name())
        .shopState(shop == null ? null : shop.state())
        .role(m.getRole())
        .relationship(m.getRelationship())
        .active(m.isActive())
        .joinedAt(m.getJoinedAt())
        .endedAt(m.getEndedAt())
        .hrDesignation(employee == null ? null : employee.designation())
        .hrEmployeeCode(employee == null ? null : employee.code())
        .customPermissions(m.getPermissions() != null)
        .build();
  }

  private static AuditMembershipRow legacyRow(UserAccount u, Map<String, ShopSummary> shops) {
    ShopSummary shop = shops.get(u.getShopId());
    return AuditMembershipRow.builder()
        .shopId(u.getShopId())
        .shopName(shop == null ? null : shop.name())
        .shopState(shop == null ? null : shop.state())
        .role(u.getRole())
        .active(true)
        .build();
  }

  static Instant lastTokenIssuedAt(UserAccount u) {
    Instant newest = null;
    for (UserToken t : u.getTokens()) {
      if (t != null && t.getCreatedAt() != null && (newest == null || t.getCreatedAt().isAfter(newest))) {
        newest = t.getCreatedAt();
      }
    }
    return newest;
  }

  /** Every shop id the entries touch, for the single directory call of a page or export. */
  static List<String> shopIds(List<Entry> entries) {
    return entries.stream()
        .flatMap(e -> {
          List<String> ids = new ArrayList<>(e.memberships().stream().map(UserShopMembership::getShopId).toList());
          if (e.legacyOnly()) {
            ids.add(e.user().getShopId());
          }
          return ids.stream();
        })
        .filter(StringUtils::hasText)
        .distinct()
        .toList();
  }

  static void csvRow(CsvWriter csv, AuditUserRow r) {
    csv.row(r.getUserId(), r.getName(), new CsvWriter.Phone(r.getPhone()), r.getEmail(), r.isActive(),
        r.isInviteAccepted(), r.getCreatedAt(), r.getLastTokenIssuedAt(), shopsCell(r.getShops()),
        r.isLegacyOnly());
  }

  /** {@code Shop (ROLE · designation, CODE)} joined by {@code "; "}; ended ones end with {@code (ended date)}. */
  static String shopsCell(List<AuditMembershipRow> shops) {
    return shops.stream()
        .sorted(Comparator.comparing(AuditMembershipRow::isActive).reversed())
        .map(UserAuditRows::shopText)
        .collect(Collectors.joining("; "));
  }

  private static String shopText(AuditMembershipRow s) {
    StringBuilder text = new StringBuilder(StringUtils.hasText(s.getShopName()) ? s.getShopName() : s.getShopId());
    StringBuilder detail = new StringBuilder(s.getRole() == null ? "" : s.getRole().name());
    if (StringUtils.hasText(s.getHrDesignation())) {
      detail.append(detail.isEmpty() ? "" : " · ").append(s.getHrDesignation());
    }
    if (StringUtils.hasText(s.getHrEmployeeCode())) {
      detail.append(detail.isEmpty() ? "" : ", ").append(s.getHrEmployeeCode());
    }
    if (!detail.isEmpty()) {
      text.append(" (").append(detail).append(')');
    }
    if (!s.isActive()) {
      text.append(" (ended");
      if (s.getEndedAt() != null) {
        text.append(' ').append(ENDED_DATE.format(s.getEndedAt()));
      }
      text.append(')');
    }
    return text.toString();
  }
}
