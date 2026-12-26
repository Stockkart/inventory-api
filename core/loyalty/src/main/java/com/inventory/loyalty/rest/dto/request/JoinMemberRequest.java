package com.inventory.loyalty.rest.dto.request;

import lombok.Data;

@Data
public class JoinMemberRequest {
  private String email;
  private String code;
}
