package com.inventory.user.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.service.UserAuditQuery;
import com.inventory.user.service.UserAuditQuery.Membership;
import com.inventory.user.service.UserAuditQuery.Sort;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Query parameters of the admin Users audit ({@code /api/v1/admin/audit/users}). */
@Component
public class UserAuditQueryValidator {

  public static final int DEFAULT_SIZE = 25;
  public static final int MAX_SIZE = 100;

  /** Checks the list parameters and returns them typed, with paging defaults applied. */
  public UserAuditQuery users(String query, String role, String shopId, Boolean active, String membership,
      Boolean multiShop, String sort, Integer page, Integer size) {
    if (page != null && page < 0) {
      throw new ValidationException("page must not be negative");
    }
    if (size != null && (size < 1 || size > MAX_SIZE)) {
      throw new ValidationException("size must be between 1 and " + MAX_SIZE);
    }
    return new UserAuditQuery(trimToNull(query), parseEnum(UserRole.class, role, "role"), trimToNull(shopId),
        active, parseEnum(Membership.class, membership, "membership"), multiShop, parseSort(sort),
        page == null ? 0 : page, size == null ? DEFAULT_SIZE : size);
  }

  private static Sort parseSort(String sort) {
    if (!StringUtils.hasText(sort)) {
      return Sort.CREATED_AT;
    }
    return switch (sort.trim().toLowerCase(Locale.ROOT)) {
      case "createdat" -> Sort.CREATED_AT;
      case "name" -> Sort.NAME;
      default -> throw new ValidationException("Unknown sort '" + sort + "': use createdAt or name");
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
