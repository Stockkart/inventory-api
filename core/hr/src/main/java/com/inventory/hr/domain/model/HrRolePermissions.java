package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.user.domain.model.UserRole;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The shop's HR role grid (R1.3), unique {@code shopId}. Keys are ADMIN, MANAGER and CASHIER; a
 * missing key uses the R1.4 default row. OWNER is never stored (always every permission). Every
 * stored row is closed under {@link HrPermission#requires()}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_role_permissions")
public class HrRolePermissions {

  @Id private String id;
  private String shopId;
  private Map<UserRole, List<HrPermission>> roles = new LinkedHashMap<>();
  /**
   * Every permission that existed when the grid was last saved. A permission missing here was
   * added later, so a stored row takes its role default for it ({@code HrAccessService.rowFor}).
   * null = saved before this field existed: the original ten (everything but SELF_CHECK_IN).
   */
  private List<HrPermission> knownPermissions;
  /** People the owner gave their own permissions instead of their role's row; null = none. */
  private List<MemberRow> members;
  private Instant createdAt;
  private Instant updatedAt;
  private String updatedByUserId;

  /**
   * One person's own permissions. They count only while the person still has {@code role}, so
   * moving an Admin to Cashier never leaves payroll access behind.
   */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MemberRow {
    private String userId;
    private UserRole role;
    private List<HrPermission> permissions;
    /** What the owner's screen showed when saving; any other permission follows the role's row. */
    private List<HrPermission> knownPermissions;
  }
}
