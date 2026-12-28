package com.inventory.credit.rest.dto.response;

import com.inventory.credit.api.CreditBalanceStatus;
import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Data;

/** One customer's open balance: {@code amount} is never negative, {@code status} says who owes. */
@Data
@AllArgsConstructor
public class CustomerBalanceResponse {

  private String customerId;
  private CreditBalanceStatus status;
  private BigDecimal amount;
}
