package com.inventory.user.rest.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.mapper.UserMapper;
import com.inventory.user.rest.dto.response.LoginResponse;
import com.inventory.user.rest.dto.response.SeenGuidesResponse;
import com.inventory.user.rest.dto.response.SignupResponse;
import com.inventory.user.rest.dto.response.UserResponse;
import com.inventory.user.rest.dto.response.UserShopListResponse;
import com.inventory.user.service.AuthService;
import com.inventory.user.service.GuideSeenService;
import com.inventory.user.service.UserShopMembershipService;
import com.inventory.user.service.signup.SignupOtpService;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/** guided-tour R4.1, R4.2: the seen list travels with the user, and is changed for the caller only. */
@ExtendWith(MockitoExtension.class)
class AuthControllerGuideSeenTest {

  @Mock private AuthService authService;
  @Mock private SignupOtpService signupOtpService;
  @Mock private UserShopMembershipService membershipService;
  @Mock private GuideSeenService guideSeenService;
  @Spy private UserMapper userMapper = Mappers.getMapper(UserMapper.class);
  @InjectMocks private AuthController authController;

  private static UserAccount account(List<String> seen) {
    UserAccount account = new UserAccount();
    account.setUserId("u1");
    account.setEmail("owner@example.com");
    account.setName("Owner One");
    account.setRole(UserRole.OWNER);
    account.setShopId("shop-1");
    account.setActive(true);
    account.setSeenGuides(seen == null ? null : new ArrayList<>(seen));
    return account;
  }

  @Test
  void markingSeenActsOnTheSessionsUserAndAnswersTheList() {
    when(guideSeenService.markSeen("u1", "scan-sell")).thenReturn(List.of("product-entry", "scan-sell"));
    MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/auth/me/guides/scan-sell/seen");
    // AuthenticationInterceptor puts the token's user here
    request.setAttribute("userId", "u1");
    // nothing the caller sends can name another account
    request.addParameter("userId", "someone-else");
    request.addHeader("X-User-Id", "someone-else");

    ResponseEntity<ApiResponse<SeenGuidesResponse>> response = authController.markGuideSeen("scan-sell", request);

    assertEquals(List.of("product-entry", "scan-sell"), response.getBody().getData().getSeenGuides());
    verify(guideSeenService).markSeen("u1", "scan-sell");
  }

  @Test
  void markingSeenWithoutASessionIsRefused() {
    MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/auth/me/guides/scan-sell/seen");
    request.addParameter("userId", "someone-else");

    assertThrows(AuthenticationException.class, () -> authController.markGuideSeen("scan-sell", request));
    verifyNoInteractions(guideSeenService);
  }

  @Test
  void meCarriesTheSeenList() throws Exception {
    when(membershipService.getShopsForUser("u1")).thenReturn(new UserShopListResponse(List.of()));
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
    request.setAttribute("userAccount", account(List.of("scan-sell")));

    UserResponse body = authController.getCurrentUser(request).getBody().getData();

    assertEquals(List.of("scan-sell"), body.getSeenGuides());
  }

  @Test
  void anAccountThatHasSeenNothingAnswersAnEmptyListNotNull() throws Exception {
    when(membershipService.getShopsForUser("u1")).thenReturn(new UserShopListResponse(List.of()));
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
    request.setAttribute("userAccount", account(null));

    ResponseEntity<ApiResponse<UserResponse>> response = authController.getCurrentUser(request);

    // the web tells "nothing seen" ([]) from "this server does not know about tours" (absent)
    String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(response.getBody());
    assertTrue(json.contains("\"seenGuides\":[]"), json);
  }

  @Test
  void loginAndSignupSummariesCarryTheSeenList() {
    LoginResponse.UserSummary login = userMapper.toUserSummary(account(List.of("scan-sell")));
    SignupResponse.UserSummary signup = userMapper.toSignupUserSummary(account(null));

    assertEquals(List.of("scan-sell"), login.getSeenGuides());
    assertEquals(List.of(), signup.getSeenGuides());
  }
}
