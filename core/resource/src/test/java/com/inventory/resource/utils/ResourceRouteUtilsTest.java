package com.inventory.resource.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.resource.domain.model.TutorialResource;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ResourceRouteUtilsTest {

  private static TutorialResource on(String... routes) {
    return TutorialResource.builder().videoKey("k").title("t").routePaths(List.of(routes)).build();
  }

  @ParameterizedTest
  @CsvSource({
      "'', /dashboard",
      "dashboard/scan-sell, /dashboard/scan-sell",
      "/dashboard/scan-sell/, /dashboard/scan-sell",
      "'  /dashboard/history ', /dashboard/history"})
  void normalisesPaths(String raw, String expected) {
    assertThat(ResourceRouteUtils.normalizePath(raw)).isEqualTo(expected);
  }

  @Test
  void matchesTheExactPathAndPagesUnderIt() {
    TutorialResource attendance = on("/dashboard/hr/attendance");
    assertThat(ResourceRouteUtils.matchesRoute(attendance, "/dashboard/hr/attendance")).isTrue();
    assertThat(ResourceRouteUtils.matchesRoute(attendance, "/dashboard/hr/attendance/requests")).isTrue();
    assertThat(ResourceRouteUtils.matchesRoute(attendance, "/dashboard/hr/attendance-x")).isFalse();
    assertThat(ResourceRouteUtils.matchesRoute(attendance, "/dashboard/hr")).isFalse();
  }

  @Test
  void theDashboardHomeMatchesOnlyItself() {
    TutorialResource home = on("/dashboard");
    assertThat(ResourceRouteUtils.matchesRoute(home, "/dashboard")).isTrue();
    assertThat(ResourceRouteUtils.matchesRoute(home, "/dashboard/scan-sell")).isFalse();
  }

  @Test
  void aVideoWithoutRoutesMatchesNothing() {
    assertThat(ResourceRouteUtils.matchesRoute(on(), "/dashboard")).isFalse();
  }

  @Test
  void anExactMatchScoresAboveAPrefixMatch() {
    TutorialResource exact = on("/dashboard/hr/attendance/requests");
    TutorialResource prefix = on("/dashboard/hr/attendance");
    String path = "/dashboard/hr/attendance/requests";
    assertThat(ResourceRouteUtils.routeMatchScore(exact, path))
        .isGreaterThan(ResourceRouteUtils.routeMatchScore(prefix, path));
  }

  @Test
  void excludedVerticalsAreHiddenCaseInsensitively() {
    TutorialResource retail = on("/dashboard/product-entry");
    retail.setExcludeVerticals(List.of("cafe"));
    assertThat(ResourceRouteUtils.appliesToVertical(retail, "cafe")).isFalse();
    assertThat(ResourceRouteUtils.appliesToVertical(retail, " CAFE ")).isFalse();
    assertThat(ResourceRouteUtils.appliesToVertical(retail, "grocery")).isTrue();
  }

  @Test
  void noVerticalMeansNoFiltering() {
    TutorialResource retail = on("/dashboard/product-entry");
    retail.setExcludeVerticals(List.of("cafe"));
    assertThat(ResourceRouteUtils.appliesToVertical(retail, null)).isTrue();
    assertThat(ResourceRouteUtils.appliesToVertical(retail, " ")).isTrue();
    retail.setExcludeVerticals(null);
    assertThat(ResourceRouteUtils.appliesToVertical(retail, "cafe")).isTrue();
  }
}
