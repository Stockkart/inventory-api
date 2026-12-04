package com.inventory.plan.service.receipt;

/** A rendered receipt: its number and the PDF bytes. */
public record PlanReceipt(String receiptNumber, byte[] pdf) {}
