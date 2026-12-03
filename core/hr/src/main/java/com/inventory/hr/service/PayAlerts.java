package com.inventory.hr.service;

import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPaymentMethod;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

/**
 * "Payslip ready" and "Salary paid" in the Stockkart Team app (team-app-pay A3): one row per
 * linked worker. Never fails the finalise or payment that calls it: any error is logged and
 * dropped (the payslip itself is always in My pay).
 */
@Slf4j
@Component
public class PayAlerts {

  private static final DateTimeFormatter DAY =
      DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH);

  @Autowired private MongoTemplate mongoTemplate;

  @Autowired private HrNotificationService notificationService;

  /** After finalise: "Your payslip for November 2026 is ready." */
  public void payslipsReady(String shopId, String period, Collection<String> employeeIds) {
    send(shopId, employeeIds, HrNotificationType.PAYSLIP_READY,
        "Your payslip for " + PeriodLockService.monthLabel(period) + " is ready.");
  }

  /** After a payment batch: "Your salary for November 2026 was paid (UPI) on 3 Dec 2026." */
  public void salaryPaid(String shopId, String period, Collection<String> employeeIds,
      HrPaymentMethod method, LocalDate paidOn) {
    send(shopId, employeeIds, HrNotificationType.SALARY_PAID,
        "Your salary for " + PeriodLockService.monthLabel(period) + " was paid"
            + (method != null ? " (" + methodLabel(method) + ")" : "") + " on "
            + paidOn.format(DAY) + ".");
  }

  private void send(String shopId, Collection<String> employeeIds, HrNotificationType type,
      String text) {
    if (employeeIds == null || employeeIds.isEmpty()) {
      return;
    }
    try {
      Query q = Query.query(Criteria.where("shopId").is(shopId).and("_id").in(employeeIds)
          .and("userId").ne(null));
      q.fields().include("userId");
      q.maxTimeMsec(HrQueryRunner.SCREEN_MAX_TIME_MS);
      List<Employee> linked = mongoTemplate.find(q, Employee.class);
      Map<String, String> texts = new LinkedHashMap<>();
      for (Employee e : linked) {
        texts.put(e.getUserId(), text);
      }
      notificationService.notifyWorkers(shopId, texts, type);
    } catch (RuntimeException e) {
      log.error("[hr-pay-alerts] could not send {} for shop {}: {}", type, shopId,
          e.getClass().getSimpleName());
    }
  }

  static String methodLabel(HrPaymentMethod method) {
    return switch (method) {
      case CASH -> "cash";
      case BANK -> "bank transfer";
      case UPI -> "UPI";
    };
  }
}
