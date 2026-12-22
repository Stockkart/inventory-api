package com.inventory.app.config;

import com.inventory.app.interceptor.AdminAuthenticationInterceptor;
import com.inventory.app.interceptor.BrokerAuthenticationInterceptor;
import com.inventory.app.interceptor.AuthenticationInterceptor;
import com.inventory.app.interceptor.EntitlementInterceptor;
import com.inventory.app.interceptor.PlanExpiryInterceptor;
import com.inventory.app.interceptor.RbacModuleInterceptor;
import com.inventory.hr.service.AttendanceAppAuthInterceptor;
import com.inventory.hr.service.WorkerCredentialInterceptor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CorsConfig implements WebMvcConfigurer {

  /**
   * Paths outside the Bearer chain (authentication, RBAC, plan expiry). Mirrors {@code
   * AuthenticationInterceptor.PUBLIC_ENDPOINTS} / {@code PUBLIC_ENDPOINT_PATTERNS} (AGENTS X3).
   */
  private static final List<String> PUBLIC_PATHS = List.of(
      "/api/v1/auth/login",
      "/api/v1/auth/signup",
      "/api/v1/auth/signup/otp",
      "/api/v1/auth/forgot-password",
      "/api/v1/auth/reset-password",
      "/api/v1/auth/accept-invite",
      "/api/product/get-plugin",
      "/api/product/",
      "/m/**", // Exclude mobile upload endpoints from authentication
      "/api/public/cafe/**" // Cafe QR ordering guests: no login
  );

  /**
   * Origins of the shop app, comma-separated: the website and the desktop app's own origin
   * ({@code https://stockkart.co.in,app://stockkart}). A single value still works.
   */
  @Value("${client.url}")
  private String crossOriginUrl;

  /** Optional separate host for the table-QR guest page; allowed on the public cafe paths only. */
  @Value("${cafe.guest.url:}")
  private String cafeGuestUrl;

  /** Origin of the admin app; admin paths accept only this origin. Empty blocks cross-origin admin calls. */
  @Value("${admin.client.url:}")
  private String adminOriginUrl;

  @Autowired
  private AuthenticationInterceptor authenticationInterceptor;

  @Autowired
  private PlanExpiryInterceptor planExpiryInterceptor;

  @Autowired
  private RbacModuleInterceptor rbacModuleInterceptor;

  @Autowired
  private AdminAuthenticationInterceptor adminAuthenticationInterceptor;

  @Autowired
  private BrokerAuthenticationInterceptor brokerAuthenticationInterceptor;

  @Autowired
  private EntitlementInterceptor entitlementInterceptor;

  @Autowired
  private AttendanceAppAuthInterceptor attendanceAppAuthInterceptor;

  @Autowired
  private WorkerCredentialInterceptor workerCredentialInterceptor;

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    // Registered first: the first matching mapping wins.
    // Broker pages live in the same portal as the admin ones, so they share the admin origin.
    List<String> portalPaths = new ArrayList<>(AdminAuthenticationInterceptor.ADMIN_PATH_PATTERNS);
    portalPaths.addAll(BrokerAuthenticationInterceptor.BROKER_PATH_PATTERNS);
    for (String adminPath : portalPaths) {
      registry.addMapping(adminPath)
          .allowedOrigins(adminOriginUrl.isBlank() ? new String[0] : new String[] {adminOriginUrl})
          .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
          .allowedHeaders("*")
          .allowCredentials(true)
          .maxAge(3600);
    }

    String[] clientOrigins = splitOrigins(crossOriginUrl);

    // Registered before /api/**: the first matching mapping wins.
    if (!cafeGuestUrl.isBlank()) {
      String[] guestOrigins = Stream.concat(Arrays.stream(clientOrigins), Arrays.stream(splitOrigins(cafeGuestUrl))).toArray(String[]::new);
      registry.addMapping("/api/public/cafe/**")
          .allowedOrigins(guestOrigins)
          .allowedMethods("GET", "POST", "OPTIONS")
          .allowedHeaders("*")
          .allowCredentials(true)
          .maxAge(3600);
    }

    registry.addMapping("/api/**")
        .allowedOrigins(clientOrigins)
        .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
        .allowedHeaders("*")
        .allowCredentials(true)
        .maxAge(3600);

    registry.addMapping("/admin/**")
        .allowedOrigins(clientOrigins)
        .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
        .allowedHeaders("*")
        .allowCredentials(true)
        .maxAge(3600);

    // Allow mobile upload endpoints from any origin (for QR code scanning)
    registry.addMapping("/m/**")
        .allowedOrigins("*")
        .allowedMethods("GET", "POST", "OPTIONS")
        .allowedHeaders("*")
        .maxAge(3600);
  }

  /** "a, b,,c" → ["a", "b", "c"]; blanks dropped, so a trailing comma in the env var is harmless. */
  static String[] splitOrigins(String value) {
    if (value == null) {
      return new String[0];
    }
    List<String> origins = new ArrayList<>();
    for (String part : value.split(",")) {
      String origin = part.trim();
      if (!origin.isEmpty()) {
        origins.add(origin);
      }
    }
    return origins.toArray(new String[0]);
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    // The Attendance app's device-facing paths (HR D7) leave the Bearer chain and are authenticated
    // by the signed request envelope below. Health (/attendance-app/health) is not a device path
    // and stays on the Bearer chain; the device paths are listed one by one for that reason, and
    // the envelope interceptor is registered on exactly that list, so any other path under the
    // prefix (the removed unsigned handshake, worker-app D11) is an ordinary Bearer-chain route.
    String[] excluded = bearerChainExclusions();

    registry.addInterceptor(adminAuthenticationInterceptor)
        .addPathPatterns(AdminAuthenticationInterceptor.ADMIN_PATH_PATTERNS)
        .excludePathPatterns(AdminAuthenticationInterceptor.PUBLIC_PATHS);

    registry.addInterceptor(brokerAuthenticationInterceptor)
        .addPathPatterns(BrokerAuthenticationInterceptor.BROKER_PATH_PATTERNS)
        .excludePathPatterns(BrokerAuthenticationInterceptor.PUBLIC_PATHS);

    // Stockkart Team app (worker-app R9.1, DD3): a login and a device signature never travel
    // together. A /hr/worker request carrying an envelope header is refused here, before the token
    // is read, so the rule holds whatever the token's state. Exactly this prefix; nothing else is
    // touched.
    registry.addInterceptor(workerCredentialInterceptor)
        .addPathPatterns(WorkerCredentialInterceptor.PATH_PATTERN);

    registry.addInterceptor(authenticationInterceptor)
        .addPathPatterns("/api/**", "/admin/**")
        .excludePathPatterns(AdminAuthenticationInterceptor.ADMIN_PATH_PATTERNS)
        .excludePathPatterns(BrokerAuthenticationInterceptor.BROKER_PATH_PATTERNS)
        .excludePathPatterns(excluded);

    registry.addInterceptor(rbacModuleInterceptor)
        .addPathPatterns("/api/**")
        .excludePathPatterns(AdminAuthenticationInterceptor.ADMIN_PATH_PATTERNS)
        .excludePathPatterns(BrokerAuthenticationInterceptor.BROKER_PATH_PATTERNS)
        .excludePathPatterns(excluded);

    registry.addInterceptor(planExpiryInterceptor)
        .addPathPatterns("/api/**")
        .excludePathPatterns(AdminAuthenticationInterceptor.ADMIN_PATH_PATTERNS)
        .excludePathPatterns(BrokerAuthenticationInterceptor.BROKER_PATH_PATTERNS)
        .excludePathPatterns(excluded);

    registry.addInterceptor(entitlementInterceptor)
        .addPathPatterns("/api/**")
        .excludePathPatterns(AdminAuthenticationInterceptor.ADMIN_PATH_PATTERNS)
        .excludePathPatterns(BrokerAuthenticationInterceptor.BROKER_PATH_PATTERNS)
        .excludePathPatterns(excluded);

    registry.addInterceptor(attendanceAppAuthInterceptor)
        .addPathPatterns(AttendanceAppAuthInterceptor.DEVICE_PATH_PATTERNS.toArray(String[]::new));
  }

  private static String[] bearerChainExclusions() {
    List<String> paths = new ArrayList<>(PUBLIC_PATHS);
    paths.addAll(AttendanceAppAuthInterceptor.DEVICE_PATH_PATTERNS);
    return paths.toArray(String[]::new);
  }
}
