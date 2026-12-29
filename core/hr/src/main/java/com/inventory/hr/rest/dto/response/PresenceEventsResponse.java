package com.inventory.hr.rest.dto.response;

/**
 * Answer to {@code POST /attendance-app/presence-events} (away-alerts L4.1).
 *
 * @param stored newly stored events
 * @param duplicates events whose id the shop already had
 * @param ignored events accepted but not kept: not checked in at the time, Away alerts off for the
 *     shop, or the employee left out of them
 */
public record PresenceEventsResponse(int stored, int duplicates, int ignored) {}
