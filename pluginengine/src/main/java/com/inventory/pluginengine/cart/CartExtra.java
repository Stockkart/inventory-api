package com.inventory.pluginengine.cart;

import java.math.BigDecimal;

/**
 * An extra chosen on a menu line, with the names and price as they were when it was sold, so a bill
 * and a credit note stay faithful if the menu changes afterwards.
 */
public record CartExtra(
    String groupId, String groupName, String optionId, String name, BigDecimal price) {}
