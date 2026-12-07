package com.inventory.user.rest.dto.response;

import com.inventory.user.domain.model.UserRole;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Counts over every user account of the admin Users audit; filters do not change them. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditUsersSummary {
  private long totalUsers;
  private long active;
  private long inactive;
  /** One entry per role; shop roles from active memberships, SUPER_USER from the account's own role. */
  private Map<UserRole, Long> byRole;
  private long owners;
  private long multiShopUsers;
  private long usersWithoutShop;
  private long pendingInvites;
}
