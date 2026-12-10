package com.inventory.user.rest.dto.request;

import com.inventory.user.domain.model.UserRole;
import lombok.Data;

/** Step 1 of a web e-mail sign-up: the sign-up form, before the account exists. */
@Data
public class SignupOtpRequest {
  private String name;
  private String email;
  private String password;
  private String phone;
  private String shopId;
  private UserRole role;
  private String deviceId;
  private String source;
}
