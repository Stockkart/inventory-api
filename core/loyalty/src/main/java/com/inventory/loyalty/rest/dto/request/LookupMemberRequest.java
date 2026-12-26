package com.inventory.loyalty.rest.dto.request;

import lombok.Data;

@Data
public class LookupMemberRequest {
  private String phone;
  /** Optional: when sent, the answer says whether it matches the member's email. */
  private String email;
}
