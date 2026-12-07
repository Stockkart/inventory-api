package com.inventory.user.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One user with the invitations and join requests still waiting for an answer. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditUserDetailResponse {
  private AuditUserRow user;
  private List<InvitationDto> pendingInvitations;
  private List<JoinRequestDto> pendingJoinRequests;
}
