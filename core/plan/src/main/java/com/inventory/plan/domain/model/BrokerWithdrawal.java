package com.inventory.plan.domain.model;

import com.inventory.user.api.BrokerDirectory.BankSnapshot;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A broker's request to be paid its whole available balance. The amount, bank snapshot and TDS figures are
 * copied at apply time and never change. One OPEN request per broker (unique partial index); one decision
 * per request (conditional update where status is OPEN).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "broker_withdrawals")
public class BrokerWithdrawal {

  @Id
  private String id;
  private String brokerId;
  private BigDecimal amount;
  private BrokerWithdrawalStatus status;
  /** The WITHDRAWAL_HOLD ledger row that froze the amount. */
  private String holdRowId;
  /** Holder, bank, masked account and IFSC at apply time. */
  private BankSnapshot bankSnapshot;
  /** The full account number at apply time, encrypted; only the audited admin reveal reads it. Never in a response. */
  private String bankAccountCipher;
  private BigDecimal tdsPercent;
  private BigDecimal tdsAmount;
  /** Amount less TDS: what the manual payment should be. */
  private BigDecimal netPayable;
  private String utr;
  private String rejectReason;
  private Instant requestedAt;
  private Instant decidedAt;
  private String decidedByAdminId;
}
