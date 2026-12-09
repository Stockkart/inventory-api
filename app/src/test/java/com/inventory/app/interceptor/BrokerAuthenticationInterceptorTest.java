package com.inventory.app.interceptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.user.api.AdminSessions;
import com.inventory.user.api.BrokerSessions;
import com.inventory.user.api.BrokerSessions.BrokerPrincipal;
import com.inventory.user.api.BrokerStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.AntPathMatcher;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(MockitoExtension.class)
class BrokerAuthenticationInterceptorTest {

  @Mock
  private BrokerSessions brokerSessions;
  @Mock
  private AdminSessions adminSessions;

  @InjectMocks
  private BrokerAuthenticationInterceptor interceptor;

  @Test
  void validBrokerSessionSetsTheBrokerId() {
    when(brokerSessions.authenticate("broker-token")).thenReturn(new BrokerPrincipal("b1", BrokerStatus.PENDING));
    MockHttpServletRequest request = request("GET", "/api/v1/broker/auth/me", "broker-token");

    assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), null)).isTrue();
    assertThat(request.getAttribute("brokerId")).isEqualTo("b1");
    assertThat(request.getAttribute("adminId")).isNull();
  }

  @Test
  void missingTokenIsRefusedWithoutALookup() {
    assertThatThrownBy(() -> interceptor.preHandle(request("GET", "/api/v1/broker/auth/me", null),
        new MockHttpServletResponse(), null))
        .isInstanceOf(AuthenticationException.class).hasMessage("Broker sign-in required");
    verifyNoInteractions(brokerSessions);
  }

  @Test
  void anAdminTokenOnBrokerPathsAndABrokerTokenOnAdminPathsBothGet401() {
    when(brokerSessions.authenticate("admin-token"))
        .thenThrow(new AuthenticationException(ErrorCode.UNAUTHORIZED, "sign in again"));
    when(adminSessions.authenticate("broker-token"))
        .thenThrow(new AuthenticationException(ErrorCode.UNAUTHORIZED, "sign in again"));
    AdminAuthenticationInterceptor admin = new AdminAuthenticationInterceptor();
    org.springframework.test.util.ReflectionTestUtils.setField(admin, "adminSessions", adminSessions);

    assertThatThrownBy(() -> interceptor.preHandle(request("GET", "/api/v1/broker/network", "admin-token"),
        new MockHttpServletResponse(), null)).isInstanceOf(AuthenticationException.class);
    assertThatThrownBy(() -> admin.preHandle(request("GET", "/api/v1/admin/brokers", "broker-token"),
        new MockHttpServletResponse(), null)).isInstanceOf(AuthenticationException.class);
  }

  @Test
  void rulesVoucherAndNoticePathsAreBrokerOnlyAndAdminRulesPathsAreAdminOnly() {
    AntPathMatcher matcher = new AntPathMatcher();
    for (String path : new String[] {"/api/v1/broker/vouchers", "/api/v1/broker/vouchers/v1/active",
        "/api/v1/broker/vouchers/preview", "/api/v1/broker/network/c1/rules/commission-rule",
        "/api/v1/broker/me/rules", "/api/v1/broker/notices/n1/read"}) {
      assertThat(matcher.match("/api/v1/broker/**", path)).as(path).isTrue();
      assertThatThrownBy(() -> interceptor.preHandle(request("GET", path, null), new MockHttpServletResponse(), null))
          .as(path).isInstanceOf(AuthenticationException.class);
    }
    when(adminSessions.authenticate("broker-token"))
        .thenThrow(new AuthenticationException(ErrorCode.UNAUTHORIZED, "sign in again"));
    AdminAuthenticationInterceptor admin = new AdminAuthenticationInterceptor();
    org.springframework.test.util.ReflectionTestUtils.setField(admin, "adminSessions", adminSessions);
    assertThatThrownBy(() -> admin.preHandle(request("PUT", "/api/v1/admin/brokers/b1/pool-rule", "broker-token"),
        new MockHttpServletResponse(), null)).isInstanceOf(AuthenticationException.class);
  }

  @Test
  void publicPathsAreTheFourAuthEntryPoints() {
    assertThat(BrokerAuthenticationInterceptor.PUBLIC_PATHS).containsExactlyInAnyOrder(
        "/api/v1/broker/auth/login", "/api/v1/broker/auth/accept-invite",
        "/api/v1/broker/auth/forgot-password", "/api/v1/broker/auth/reset-password");
    assertThat(BrokerAuthenticationInterceptor.BROKER_PATH_PATTERNS).containsExactly("/api/v1/broker/**");
  }

  private static MockHttpServletRequest request(String method, String path, String token) {
    MockHttpServletRequest request = new MockHttpServletRequest(method, path);
    if (token != null) {
      request.addHeader("Authorization", "Bearer " + token);
    }
    return request;
  }
}
