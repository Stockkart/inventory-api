package com.inventory.user.rest.dto.response;

import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One user account in the admin Users audit; never carries passwords or tokens. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditUserRow {
  private String userId;
  private String name;
  private String phone;
  private String email;
  private boolean active;
  private boolean inviteAccepted;
  private Instant createdAt;
  /** Newest session start still stored (expired tokens are deleted), null when none. */
  private Instant lastTokenIssuedAt;
  /** No membership rows: the shop and role come from the old users.shopId / users.role fields. */
  private boolean legacyOnly;
  private List<AuditMembershipRow> shops;
}
