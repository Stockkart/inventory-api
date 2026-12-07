package com.inventory.plan.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.service.audit.AuditKind;
import com.inventory.plan.service.audit.ShopAuditQuery;
import com.inventory.plan.service.audit.ShopAuditSort;
import com.inventory.plan.service.audit.ShopDisplayStatus;
import com.inventory.plan.service.audit.TransactionAuditQuery;
import com.inventory.plan.service.audit.TransactionDateBy;
import com.inventory.plan.service.audit.WalletAuditQuery;
import com.inventory.plan.domain.model.ShopCreditSource;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Query parameters of the admin audit pages ({@code /api/v1/admin/audit/**}). */
@Component
public class AuditQueryValidator {

  public static final int DEFAULT_SIZE = 25;
  public static final int MAX_SIZE = 100;
  public static final int MAX_EXPIRING_DAYS = 366;
  /** Date range of the transaction and wallet lists, as in Revenue MIS: default 30 days, at most 366. */
  public static final int DEFAULT_RANGE_DAYS = 30;
  public static final int MAX_RANGE_DAYS = 366;
  /** Stored plan order statuses the transaction list filters on. */
  public static final List<String> ORDER_STATUSES = List.of(PlanPaymentConstants.STATUS_CREATED,
      PlanPaymentConstants.STATUS_PAYMENT_PENDING, PlanPaymentConstants.STATUS_PAID,
      PlanPaymentConstants.STATUS_FULFILLED, PlanPaymentConstants.STATUS_PAYMENT_FAILED,
      PlanPaymentConstants.STATUS_EXPIRED, PlanPaymentConstants.STATUS_FULFILMENT_FAILED,
      PlanPaymentConstants.STATUS_CANCELLED, PlanPaymentConstants.STATUS_REFUNDED);

  /** Checks the shop list parameters and returns them typed, with paging defaults applied. */
  public ShopAuditQuery shops(String query, String status, Integer expiringWithinDays, String planCode,
      Boolean hasAddOns, Boolean includeInactive, String sort, Integer page, Integer size) {
    if (expiringWithinDays != null && (expiringWithinDays < 1 || expiringWithinDays > MAX_EXPIRING_DAYS)) {
      throw new ValidationException("expiringWithinDays must be between 1 and " + MAX_EXPIRING_DAYS);
    }
    return new ShopAuditQuery(trimToNull(query), parseEnum(ShopDisplayStatus.class, status, "status"),
        expiringWithinDays, trimToNull(planCode), hasAddOns, Boolean.TRUE.equals(includeInactive),
        sort == null || sort.isBlank() ? ShopAuditSort.EXPIRES_AT : parseSort(sort),
        pageOf(page), sizeOf(size));
  }

  /**
   * Checks the transaction list parameters and returns them typed. The range is inclusive IST days,
   * resolved like Revenue MIS ({@code to} defaults to {@code today}, {@code from} to 30 days before
   * {@code to}); with {@code shopId} and neither date the range is dropped (the shop's whole history).
   */
  public TransactionAuditQuery transactions(String dateBy, LocalDate from, LocalDate to, String status,
      Boolean refunded, String shopId, String kind, String query, Integer page, Integer size, LocalDate today) {
    String shop = trimToNull(shopId);
    LocalDate[] range = range(shop, from, to, today);
    return new TransactionAuditQuery(parseDateBy(dateBy), range[0], range[1], parseStatus(status), refunded, shop,
        parseEnum(AuditKind.class, kind, "kind"), trimToNull(query), pageOf(page), sizeOf(size));
  }

  /** Checks the wallet ledger parameters and returns them typed; the range rules are the transaction list's. */
  public WalletAuditQuery wallet(LocalDate from, LocalDate to, String shopId, String source, String query,
      Integer page, Integer size, LocalDate today) {
    String shop = trimToNull(shopId);
    LocalDate[] range = range(shop, from, to, today);
    return new WalletAuditQuery(range[0], range[1], shop, parseEnum(ShopCreditSource.class, source, "source"),
        trimToNull(query), pageOf(page), sizeOf(size));
  }

  /** {@code [start, end]} inclusive IST days, or {@code [null, null]} for one shop's whole history. */
  private static LocalDate[] range(String shop, LocalDate from, LocalDate to, LocalDate today) {
    LocalDate end = null;
    LocalDate start = null;
    if (shop == null || from != null || to != null) {
      end = to != null ? to : today;
      start = from != null ? from : end.minusDays(DEFAULT_RANGE_DAYS - 1L);
      if (start.isAfter(end)) {
        throw new ValidationException("'from' must not be after 'to'");
      }
      if (ChronoUnit.DAYS.between(start, end) >= MAX_RANGE_DAYS) {
        throw new ValidationException("The range covers at most " + MAX_RANGE_DAYS + " days");
      }
    }
    return new LocalDate[] {start, end};
  }

  public int pageOf(Integer page) {
    if (page != null && page < 0) {
      throw new ValidationException("page must not be negative");
    }
    return page == null ? 0 : page;
  }

  public int sizeOf(Integer size) {
    if (size != null && (size < 1 || size > MAX_SIZE)) {
      throw new ValidationException("size must be between 1 and " + MAX_SIZE);
    }
    return size == null ? DEFAULT_SIZE : size;
  }

  private static ShopAuditSort parseSort(String sort) {
    return switch (sort.trim().toLowerCase(Locale.ROOT)) {
      case "expiresat" -> ShopAuditSort.EXPIRES_AT;
      case "name" -> ShopAuditSort.NAME;
      case "lastpaidat" -> ShopAuditSort.LAST_PAID_AT;
      default -> throw new ValidationException("Unknown sort '" + sort + "': use expiresAt, name or lastPaidAt");
    };
  }

  private static TransactionDateBy parseDateBy(String dateBy) {
    TransactionDateBy parsed = parseEnum(TransactionDateBy.class, dateBy, "dateBy");
    return parsed == null ? TransactionDateBy.PAID : parsed;
  }

  private static String parseStatus(String status) {
    if (!StringUtils.hasText(status)) {
      return null;
    }
    String upper = status.trim().toUpperCase(Locale.ROOT);
    if (!ORDER_STATUSES.contains(upper)) {
      throw new ValidationException("Unknown status '" + status + "'");
    }
    return upper;
  }

  private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, String field) {
    if (!StringUtils.hasText(value)) {
      return null;
    }
    try {
      return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new ValidationException("Unknown " + field + " '" + value + "'");
    }
  }

  private static String trimToNull(String value) {
    return StringUtils.hasText(value) ? value.trim() : null;
  }
}
