package com.inventory.user.rest.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.util.ClientIps;
import com.inventory.user.rest.dto.request.SignupOtpRequest;
import com.inventory.user.rest.dto.response.SignupOtpResponse;
import com.inventory.user.service.signup.SignupOtpService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

@ExtendWith(MockitoExtension.class)
class AuthControllerSignupOtpTest {

  @Mock private SignupOtpService signupOtpService;
  @InjectMocks private AuthController controller;

  @Test
  void signupOtpControllerKeysLimiterOnForwardedIp() {
    MockHttpServletRequest http = new MockHttpServletRequest("POST", "/api/v1/auth/signup/otp");
    http.setRemoteAddr("10.0.0.1");
    http.addHeader("X-Forwarded-For", "1.1.1.1, 2.2.2.2");
    SignupOtpRequest request = new SignupOtpRequest();
    SignupOtpResponse answer = new SignupOtpResponse(true, 600, 60);
    when(signupOtpService.request(request, "2.2.2.2")).thenReturn(answer);

    SignupOtpResponse body = controller.signupOtp(request, http).getBody().getData();

    assertEquals("2.2.2.2", ClientIps.of(http));
    verify(signupOtpService).request(request, ClientIps.of(http));
    assertEquals(answer, body);
  }
}
