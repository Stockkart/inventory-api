package com.inventory.plan.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.service.audit.ShopAuditQuery;
import com.inventory.plan.service.audit.ShopAuditSort;
import com.inventory.plan.service.audit.ShopDisplayStatus;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Query parameters of the admin audit pages ({@code /api/v1/admin/audit/**}). */
@Component
public class AuditQueryValidator {

  public static final int DEFAULT_SIZE = 25;
  public static final int MAX_SIZE = 100;
  public static final int MAX_EXPIRING_DAYS = 366;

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
