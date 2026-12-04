package com.inventory.plan.domain.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Last receipt number handed out in one financial year, minted atomically with Mongo
 * {@code findAndModify}. {@code id} is the financial year, e.g. {@code 2026-27}. One sequence for
 * all of StockKart, since StockKart is the seller on every plan receipt.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "plan_receipt_sequences")
public class PlanReceiptSequence {

  @Id private String id;
  private long seq;
}
