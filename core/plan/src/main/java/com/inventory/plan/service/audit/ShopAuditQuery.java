package com.inventory.plan.service.audit;

/**
 * Filters, sort and paging of the audit shop list; built by {@code AuditQueryValidator}.
 * {@code page} is zero-based. Null filters mean "any".
 */
public record ShopAuditQuery(String query, ShopDisplayStatus status, Integer expiringWithinDays,
    String planCode, Boolean hasAddOns, boolean includeInactive, ShopAuditSort sort, int page, int size) {}
