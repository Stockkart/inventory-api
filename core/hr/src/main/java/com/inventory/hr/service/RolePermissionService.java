package com.inventory.hr.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.HrRolePermissions;
import com.inventory.hr.domain.model.enums.HrAuditAction;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.repository.HrRolePermissionsRepository;
import com.inventory.hr.rest.dto.request.UpdateHrMemberPermissionsRequest;
import com.inventory.hr.rest.dto.request.UpdateHrRolePermissionsRequest;
import com.inventory.hr.rest.dto.response.HrRolePermissionsResponse;
import com.inventory.hr.service.HrAuditService.AuditEntry;
import com.inventory.hr.validation.RolePermissionValidator;
import com.inventory.user.api.ShopTeam;
import com.inventory.user.domain.model.UserRole;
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
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * The shop's HR role grid (R1.3) and the people with their own permissions instead of their role's.
 * Owner only, both to read and to save.
 */
@Slf4j
@Service
public class RolePermissionService {

  @Autowired private HrRolePermissionsRepository repository;

  @Autowired private RolePermissionValidator validator;

  @Autowired private HrPermissionGuard guard;

  @Autowired private HrAuditService auditService;

  @Autowired private ShopTeam shopTeam;

  public HrRolePermissionsResponse get(String userId, String shopId) {
    guard.requireOwner(userId, shopId);
    return toResponse(repository.findByShopId(shopId).orElse(null));
  }

  /**
   * Saves the given rows closed under {@link HrPermission#requires()}: ticking RUN_PAYROLL also
   * stores VIEW_SALARIES and VIEW_EMPLOYEES, so a role can never act on pay it cannot see. Rows
   * not sent keep their current value. Saving the same grid twice stores the same rows.
   */
  public HrRolePermissionsResponse update(
      String userId, String shopId, UpdateHrRolePermissionsRequest request) {
    guard.requireOwner(userId, shopId);
    Map<UserRole, Set<HrPermission>> rows = validator.validateAndParse(request);
    HrRolePermissions grid = repository.findByShopId(shopId).orElseGet(() -> newGrid(shopId));
    Map<String, Object> before = rowsSnapshot(grid);
    // what this save decides: what the shop decided before, what the client says its grid
    // shows, and anything ticked for any role; the rest keeps its role default (old clients)
    Set<HrPermission> known = EnumSet.noneOf(HrPermission.class);
    known.addAll(HrAccessService.knownPermissions(grid));
    known.addAll(validator.parseKnown(request));
    rows.values().forEach(known::addAll);
    Map<UserRole, List<HrPermission>> stored = new LinkedHashMap<>();
    for (UserRole role : HrAccessService.GRID_ROLES) {
      Set<HrPermission> row = rows.containsKey(role)
          ? HrAccessService.withUnknownDefaults(role, rows.get(role), known)
          : HrAccessService.rowFor(role, grid);
      stored.put(role, new ArrayList<>(row));
    }
    grid.setRoles(stored);
    grid.setKnownPermissions(new ArrayList<>(known));
    grid.setUpdatedAt(Instant.now());
    grid.setUpdatedByUserId(userId);
    HrRolePermissions saved = save(grid);
    auditService.record(AuditEntry.of(shopId, userId, HrAuditAction.ROLE_PERMISSIONS_CHANGED,
        "HR_ROLE_PERMISSIONS", saved.getId(), before, rowsSnapshot(saved)));
    return toResponse(saved);
  }

  /** Gives one person their own HR permissions, which then replace their role's row. */
  public HrRolePermissionsResponse updateMember(String userId, String shopId, String memberUserId,
      UpdateHrMemberPermissionsRequest request) {
    guard.requireOwner(userId, shopId);
    validator.validateMember(request);
    Set<HrPermission> permissions = HrPermission.closure(validator.parse(request.getPermissions()));
    Set<HrPermission> known = validator.parse(request.getKnownPermissions());
    known.addAll(permissions);
    UserRole role = memberRole(shopId, memberUserId);
    return saveMember(userId, shopId, memberUserId, role, new HrRolePermissions.MemberRow(
        memberUserId, role, new ArrayList<>(permissions), new ArrayList<>(known)));
  }

  /** Puts one person back on their role's row. Safe to repeat. */
  public HrRolePermissionsResponse resetMember(String userId, String shopId, String memberUserId) {
    guard.requireOwner(userId, shopId);
    return saveMember(userId, shopId, memberUserId, memberRole(shopId, memberUserId), null);
  }

  private HrRolePermissionsResponse saveMember(String userId, String shopId, String memberUserId,
      UserRole role, HrRolePermissions.MemberRow own) {
    HrRolePermissions grid = repository.findByShopId(shopId).orElseGet(() -> newGrid(shopId));
    Map<String, Object> before = memberSnapshot(memberUserId, role, grid);
    List<HrRolePermissions.MemberRow> members =
        new ArrayList<>(grid.getMembers() != null ? grid.getMembers() : List.of());
    members.removeIf(m -> m.getUserId().equals(memberUserId));
    if (own != null) {
      members.add(own);
    }
    grid.setMembers(members);
    HrRolePermissions saved = save(grid);
    auditService.record(AuditEntry.of(shopId, userId, HrAuditAction.MEMBER_PERMISSIONS_CHANGED,
        "HR_MEMBER_PERMISSIONS", memberUserId, before, memberSnapshot(memberUserId, role, saved)));
    return toResponse(saved);
  }

  /** Role of an active member of this shop who can have HR permissions: not the owner or a worker. */
  private UserRole memberRole(String shopId, String memberUserId) {
    ShopTeam.Member member = shopTeam.member(shopId, memberUserId)
        .orElseThrow(() -> new ResourceNotFoundException(
            "Shop membership", "userId", memberUserId));
    if (member.owner()) {
      throw new ValidationException("Owner access cannot be changed");
    }
    return HrAccessService.GRID_ROLES.stream()
        .filter(r -> r.name().equals(member.role()))
        .findFirst()
        .orElseThrow(() -> new ValidationException("This person cannot have HR permissions"));
  }

  private static HrRolePermissions newGrid(String shopId) {
    HrRolePermissions fresh = new HrRolePermissions();
    fresh.setShopId(shopId);
    fresh.setCreatedAt(Instant.now());
    return fresh;
  }

  private HrRolePermissions save(HrRolePermissions grid) {
    try {
      return repository.save(grid);
    } catch (DuplicateKeyException e) {
      // two first saves raced on the unique shopId index
      throw new BaseException(ErrorCode.HR_CONCURRENT_UPDATE,
          ErrorCode.HR_CONCURRENT_UPDATE.getMessage());
    } catch (DataAccessException e) {
      log.error("Database error while saving HR role grid for shop {}: {}", grid.getShopId(), e.getMessage());
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error saving HR permissions");
    }
  }

  static HrRolePermissionsResponse toResponse(HrRolePermissions grid) {
    Map<String, List<String>> roles = new LinkedHashMap<>();
    for (UserRole role : HrAccessService.GRID_ROLES) {
      roles.put(role.name(), names(HrAccessService.rowFor(role, grid)));
    }
    Map<String, List<String>> requires = new LinkedHashMap<>();
    for (HrPermission p : HrPermission.values()) {
      if (!p.requires().isEmpty()) {
        requires.put(p.name(), names(p.requires()));
      }
    }
    List<HrRolePermissionsResponse.Member> members = grid == null || grid.getMembers() == null
        ? List.of()
        : grid.getMembers().stream()
            .map(m -> new HrRolePermissionsResponse.Member(m.getUserId(), m.getRole().name(),
                names(HrAccessService.memberRowFor(m.getUserId(), m.getRole(), grid))))
            .toList();
    return new HrRolePermissionsResponse(
        roles, requires, grid != null ? grid.getUpdatedAt() : null, members);
  }

  private static Map<String, Object> memberSnapshot(
      String memberUserId, UserRole role, HrRolePermissions grid) {
    return Map.of("role", role.name(), "permissions",
        names(HrAccessService.memberRowFor(memberUserId, role, grid)));
  }

  private static Map<String, Object> rowsSnapshot(HrRolePermissions grid) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    for (UserRole role : HrAccessService.GRID_ROLES) {
      snapshot.put(role.name(), names(HrAccessService.rowFor(role, grid)));
    }
    return snapshot;
  }

  private static List<String> names(Collection<HrPermission> permissions) {
    return permissions.stream().sorted().map(HrPermission::name).toList();
  }
}
