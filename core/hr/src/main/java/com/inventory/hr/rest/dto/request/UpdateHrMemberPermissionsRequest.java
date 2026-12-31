package com.inventory.hr.rest.dto.request;

import java.util.List;
import lombok.Data;

/** One person's own HR permissions. Missing dependencies are added on save (closure). */
@Data
public class UpdateHrMemberPermissionsRequest {
  private List<String> permissions;
  /** Every permission the client shows, so an unticked one is a decision. Required. */
  private List<String> knownPermissions;
}
