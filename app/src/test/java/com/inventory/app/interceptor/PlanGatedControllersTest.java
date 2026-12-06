package com.inventory.app.interceptor;

import static org.assertj.core.api.Assertions.assertThat;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.hr.rest.controller.AdvanceController;
import com.inventory.hr.rest.controller.AttendanceAppController;
import com.inventory.hr.rest.controller.AttendanceController;
import com.inventory.hr.rest.controller.AttendanceRequestController;
import com.inventory.hr.rest.controller.HrReportController;
import com.inventory.hr.rest.controller.HrSelfServiceController;
import com.inventory.hr.rest.controller.PayrollController;
import com.inventory.product.rest.controller.InventoryController;
import com.inventory.reminders.rest.controller.EventController;
import com.inventory.reminders.rest.controller.ReminderController;
import java.lang.reflect.Method;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;

/**
 * Pins which controllers need which plan feature. The screens the UI locks (HR salary and
 * attendance, Reminders, Inventory Alert) and the endpoints behind them must agree: a screen
 * shown as locked whose API still answers is only cosmetic.
 *
 * <p>The worker-facing endpoints stay open on purpose: the Stockkart Team app's punches and the
 * employee self-service pages are not a shop-owner screen, and the notification stream feeds the
 * bell for every plan.
 */
class PlanGatedControllersTest {

  @Test
  void salaryScreensNeedSalary() {
    assertThat(onClass(PayrollController.class)).isEqualTo(PlanFeature.SALARY);
    assertThat(onClass(AdvanceController.class)).isEqualTo(PlanFeature.SALARY);
    assertThat(onMethod(HrReportController.class, "salaryRegister")).isEqualTo(PlanFeature.SALARY);
  }

  @Test
  void attendanceScreensNeedBiometricAttendance() {
    assertThat(onClass(AttendanceController.class)).isEqualTo(PlanFeature.BIOMETRIC_ATTENDANCE);
    assertThat(onClass(AttendanceRequestController.class))
        .isEqualTo(PlanFeature.BIOMETRIC_ATTENDANCE);
    assertThat(onMethod(HrReportController.class, "monthExport"))
        .isEqualTo(PlanFeature.BIOMETRIC_ATTENDANCE);
  }

  @Test
  void reminderAndInventoryAlertScreensNeedLowStockNotification() {
    assertThat(onClass(ReminderController.class)).isEqualTo(PlanFeature.LOW_STOCK_NOTIFICATION);
    assertThat(onMethod(InventoryController.class, "lowStock"))
        .isEqualTo(PlanFeature.LOW_STOCK_NOTIFICATION);
  }

  @Test
  void otherHrReportsAndInventoryEndpointsStayOpen() {
    assertThat(onMethod(HrReportController.class, "leaveBalancesExport")).isNull();
    assertThat(onClass(InventoryController.class)).isNull();
  }

  @Test
  void workerFacingEndpointsStayOpen() {
    assertThat(onClass(AttendanceAppController.class)).isNull();
    assertThat(onClass(HrSelfServiceController.class)).isNull();
    assertThat(onClass(EventController.class)).isNull();
  }

  private static PlanFeature onClass(Class<?> controller) {
    return feature(AnnotatedElementUtils.findMergedAnnotation(controller, RequiresEntitlement.class));
  }

  private static PlanFeature onMethod(Class<?> controller, String name) {
    Method method = Arrays.stream(controller.getDeclaredMethods())
        .filter(m -> m.getName().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError(controller.getSimpleName() + "." + name + " missing"));
    return feature(AnnotatedElementUtils.findMergedAnnotation(method, RequiresEntitlement.class));
  }

  private static PlanFeature feature(RequiresEntitlement annotation) {
    return annotation == null ? null : annotation.value();
  }
}
