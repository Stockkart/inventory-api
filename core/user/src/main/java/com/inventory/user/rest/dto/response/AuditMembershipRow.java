package com.inventory.user.rest.dto.response;

import com.inventory.user.domain.model.UserRole;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One shop membership of a user in the admin Users audit, active or ended. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditMembershipRow {
  private String shopId;
  private String shopName;
  private String shopState;
  private UserRole role;
  /** OWNER or INVITED; null for the entry built from a legacy account. */
  private String relationship;
  private boolean active;
  private Instant joinedAt;
  private Instant endedAt;
  private String hrDesignation;
  private String hrEmployeeCode;
  /** True when the owner set module permissions on this membership. */
  private boolean customPermissions;
}
