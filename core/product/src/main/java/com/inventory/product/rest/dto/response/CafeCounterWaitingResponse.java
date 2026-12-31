package com.inventory.product.rest.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A counter bill (no table) that is paid and still has a kitchen round not marked Served
 * (cafe-dine-in-ux I8). The Counter screen keeps it in view until Served, as a table keeps its
 * paid guest (G1).
 *
 * @param tokenNo the bill's daily token; null on a bill without one
 * @param itemCount the dishes on the bill, by quantity
 * @param takeAway true when a round of the bill went to the kitchen as take away
 */
public record CafeCounterWaitingResponse(
    String purchaseId,
    String tokenNo,
    String customerName,
    BigDecimal grandTotal,
    String paymentMethod,
    Instant paidAt,
    int itemCount,
    boolean takeAway) {}
