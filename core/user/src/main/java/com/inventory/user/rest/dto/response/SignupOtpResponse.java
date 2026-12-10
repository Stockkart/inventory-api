package com.inventory.user.rest.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Whether the sign-up needs the e-mailed code; the two timings only when it does. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SignupOtpResponse {
  private boolean otpRequired;
  private Integer expiresInSeconds;
  private Integer resendAfterSeconds;
}
