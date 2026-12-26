package com.inventory.loyalty.rest.dto.request;

import lombok.Data;

@Data
public class JoinCodeRequest {
  private String name;
  private String phone;
  private String email;
}
