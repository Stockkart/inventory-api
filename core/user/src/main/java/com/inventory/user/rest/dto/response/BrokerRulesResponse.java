package com.inventory.user.rest.dto.response;

import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.api.SellRight;
import java.time.Instant;
import java.util.List;

/** A broker's rules; {@code effectiveSellRights} is what it may actually sell after every ancestor's limits. */
public record BrokerRulesResponse(String brokerId, PoolRule poolRule, CommissionRule commissionRule,
    List<SellRight> sellRights, List<SellRight> effectiveSellRights, Instant updatedAt) {}
