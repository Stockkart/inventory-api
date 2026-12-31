package com.inventory.product.rest.dto.response;

import java.time.Instant;

/**
 * What a Served press or its undo did (cafe-dine-in-ux F3, F4).
 *
 * @param servedAt the party's last Served press after this call; null when there is none to undo
 * @param rounds counter kitchen rounds this call marked (or took back)
 * @param orders phone orders this call delivered (or took back)
 */
public record CafeServedResponse(String groupId, Instant servedAt, int rounds, int orders) {}
