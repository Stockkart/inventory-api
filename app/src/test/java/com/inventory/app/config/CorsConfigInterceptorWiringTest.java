package com.inventory.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.inventory.app.interceptor.AdminAuthenticationInterceptor;
import com.inventory.app.interceptor.AuthenticationInterceptor;
import com.inventory.app.interceptor.BrokerAuthenticationInterceptor;
import com.inventory.app.interceptor.EntitlementInterceptor;
import com.inventory.app.interceptor.PlanExpiryInterceptor;
import com.inventory.app.interceptor.RbacModuleInterceptor;
import com.inventory.hr.service.AttendanceAppAuthInterceptor;
import com.inventory.hr.service.WorkerCredentialInterceptor;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;

/** /api/v1/admin/** is guarded only by admin sessions; shop paths only by shop-user tokens. */
class CorsConfigInterceptorWiringTest {

  private final AdminAuthenticationInterceptor admin = mock(AdminAuthenticationInterceptor.class);
  private final BrokerAuthenticationInterceptor broker = mock(BrokerAuthenticationInterceptor.class);
  private final AuthenticationInterceptor shop = mock(AuthenticationInterceptor.class);
  private final RbacModuleInterceptor rbac = mock(RbacModuleInterceptor.class);
  private final PlanExpiryInterceptor planExpiry = mock(PlanExpiryInterceptor.class);
  private final EntitlementInterceptor entitlement = mock(EntitlementInterceptor.class);
  private final AttendanceAppAuthInterceptor attendanceApp = mock(AttendanceAppAuthInterceptor.class);
  private final WorkerCredentialInterceptor workerCredential =
      mock(WorkerCredentialInterceptor.class);

  @Test
  void adminPathsRunOnlyTheAdminInterceptor() {
    assertThat(interceptorsFor("/api/v1/admin/plans")).containsExactly(admin);
    assertThat(interceptorsFor("/api/v1/admin/admins/a1/active")).containsExactly(admin);
  }

  /** Shop approval keeps the normal sign-in; the SUPER_USER check runs in ShopValidator. */
  @Test
  void shopApprovalRunsTheShopUserInterceptors() {
    assertThat(interceptorsFor("/api/v1/shops/admin/shops/s1/approve"))
        .contains(shop, rbac, planExpiry, entitlement)
        .doesNotContain(admin, broker);
  }

  @Test
  void signUpCodeRequestIsPublic() {
    assertThat(interceptorsFor("/api/v1/auth/signup/otp")).isEmpty();
  }

  @Test
  void adminLoginIsPublic() {
    assertThat(interceptorsFor("/api/v1/admin/auth/login")).isEmpty();
    assertThat(interceptorsFor("/api/v1/admin/auth/reset-password")).isEmpty();
  }

  @Test
  void brokerPathsRunOnlyTheBrokerInterceptor() {
    assertThat(interceptorsFor("/api/v1/broker/network")).containsExactly(broker);
    assertThat(interceptorsFor("/api/v1/broker/invites/i1/resend")).containsExactly(broker);
  }

  @Test
  void brokerEntryPointsArePublicAndAdminPathsNeverRunTheBrokerInterceptor() {
    assertThat(interceptorsFor("/api/v1/broker/auth/login")).isEmpty();
    assertThat(interceptorsFor("/api/v1/broker/auth/accept-invite")).isEmpty();
    assertThat(interceptorsFor("/api/v1/broker/auth/forgot-password")).isEmpty();
    assertThat(interceptorsFor("/api/v1/broker/auth/reset-password")).isEmpty();
    assertThat(interceptorsFor("/api/v1/admin/brokers")).containsExactly(admin);
  }

  @Test
  void shopPathsNeverRunTheAdminInterceptor() {
    assertThat(interceptorsFor("/api/v1/shops/active-shop"))
        .contains(shop, rbac, planExpiry, entitlement)
        .doesNotContain(admin);
  }

  private List<HandlerInterceptor> interceptorsFor(String path) {
    CorsConfig config = new CorsConfig();
    ReflectionTestUtils.setField(config, "adminAuthenticationInterceptor", admin);
    ReflectionTestUtils.setField(config, "brokerAuthenticationInterceptor", broker);
    ReflectionTestUtils.setField(config, "authenticationInterceptor", shop);
    ReflectionTestUtils.setField(config, "rbacModuleInterceptor", rbac);
    ReflectionTestUtils.setField(config, "planExpiryInterceptor", planExpiry);
    ReflectionTestUtils.setField(config, "entitlementInterceptor", entitlement);
    ReflectionTestUtils.setField(config, "attendanceAppAuthInterceptor", attendanceApp);
    ReflectionTestUtils.setField(config, "workerCredentialInterceptor", workerCredential);
    ExposedRegistry registry = new ExposedRegistry();
    config.addInterceptors(registry);

    MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
    ServletRequestPathUtils.parseAndCache(request);
    return registry.mapped().stream()
        .filter(m -> m.matches(request))
        .map(MappedInterceptor::getInterceptor)
        .toList();
  }

  private static class ExposedRegistry extends InterceptorRegistry {
    List<MappedInterceptor> mapped() {
      return getInterceptors().stream().map(MappedInterceptor.class::cast).toList();
    }
  }
}
