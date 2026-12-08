package com.inventory.app.interceptor;

import com.inventory.app.observability.RequestMdc;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.user.api.BrokerSessions;
import com.inventory.user.api.BrokerSessions.BrokerPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Authenticates broker sessions on {@code /api/v1/broker/**}. Admin and shop-user tokens are not
 * broker sessions, so they get 401 here; the shop chain and the admin interceptor do not run on
 * these paths. Any broker status passes: endpoints decide what a status may do.
 */
@Component
public class BrokerAuthenticationInterceptor implements HandlerInterceptor {

  /** Ant-style patterns for {@code InterceptorRegistry}. */
  public static final List<String> BROKER_PATH_PATTERNS = List.of("/api/v1/broker/**");

  private static final String AUTH = "/api/v1/broker/auth/";
  /** Broker paths that need no session: the caller is signing in, accepting an invite or resetting. */
  public static final List<String> PUBLIC_PATHS = List.of(
      AUTH + "login", AUTH + "accept-invite", AUTH + "forgot-password", AUTH + "reset-password");

  @Autowired
  private BrokerSessions brokerSessions;

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
    if ("OPTIONS".equals(request.getMethod())) {
      return true;
    }
    String authHeader = request.getHeader("Authorization");
    if (authHeader == null || !authHeader.startsWith("Bearer ")) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Broker sign-in required");
    }
    BrokerPrincipal auth = brokerSessions.authenticate(authHeader.substring(7));

    String path = RequestPaths.lookupPath(request);
    if (RequestPaths.isSuspicious(request, path)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, "Access denied");
    }

    request.setAttribute(BrokerSessions.BROKER_ID_ATTRIBUTE, auth.brokerId());
    MDC.put(RequestMdc.USER_ID, "broker:" + auth.brokerId());
    return true;
  }
}
