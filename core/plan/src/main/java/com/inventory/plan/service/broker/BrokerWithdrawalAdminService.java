package com.inventory.plan.service.broker;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerWithdrawal;
import com.inventory.plan.domain.model.BrokerWithdrawalStatus;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import com.inventory.plan.domain.repository.BrokerWithdrawalRepository;
import com.inventory.plan.domain.repository.BrokerWithdrawalWriter;
import com.inventory.plan.mapper.BrokerWithdrawalMapper;
import com.inventory.plan.rest.dto.request.BrokerWithdrawalPayRequest;
import com.inventory.plan.rest.dto.response.BrokerBankRevealResponse;
import com.inventory.plan.rest.dto.response.BrokerWithdrawalResponse;
import com.inventory.user.api.BrokerDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * An admin pays (with a unique UTR) or rejects a withdrawal (spec 8.8). The conditional status update
 * runs first inside the transaction, so of two admins only one decides; the ledger follow-up goes in the
 * same transaction. Account numbers never reach the audit log; the UTR may.
 */
@Service
public class BrokerWithdrawalAdminService {

  static final String ALREADY_DECIDED = "This request was already decided";
  private static final Pattern UTR = Pattern.compile("^[A-Z0-9]{6,40}$");

  @Autowired
  private BrokerWithdrawalRepository withdrawals;
  @Autowired
  private BrokerWithdrawalWriter writer;
  @Autowired
  private BrokerLedgerRepository ledger;
  @Autowired
  private BrokerDirectory brokerDirectory;
  @Autowired
  private MongoTx mongoTx;
  @Autowired
  private AuditService auditService;
  @Autowired
  private BrokerWithdrawalMapper mapper;

  Clock clock = Clock.systemUTC();

  /** status is OPEN, PAID or REJECTED; blank lists every request, newest first. */
  public List<BrokerWithdrawalResponse> list(String status) {
    List<BrokerWithdrawal> found;
    if (StringUtils.hasText(status)) {
      BrokerWithdrawalStatus parsed;
      try {
        parsed = BrokerWithdrawalStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException e) {
        throw new ValidationException("Status must be OPEN, PAID or REJECTED");
      }
      found = withdrawals.findByStatusOrderByRequestedAtAsc(parsed);
    } else {
      found = withdrawals.findAllByOrderByRequestedAtDesc();
    }
    return found.stream().map(w -> {
      BrokerWithdrawalResponse r = mapper.toResponse(w);
      brokerDirectory.find(w.getBrokerId()).ifPresent(b -> r.setBrokerName(b.name()));
      return r;
    }).toList();
  }

  /** The full payee account of this request, for paying it. The audit entry records the reveal, not the values. */
  public BrokerBankRevealResponse revealBank(String adminId, String id) {
    BrokerWithdrawal w = withdrawals.findById(id).orElseThrow(() -> new ValidationException("Withdrawal not found"));
    if (w.getBankAccountCipher() == null || w.getBankSnapshot() == null) {
      throw new ValidationException("The full account number was not stored on this request");
    }
    BrokerBankRevealResponse response = new BrokerBankRevealResponse(w.getBankSnapshot().holderName(),
        w.getBankSnapshot().bankName(), brokerDirectory.decryptBankAccount(w.getBankAccountCipher()),
        w.getBankSnapshot().ifsc());
    auditService.record(AuditEntry.builder().actorUserId(adminId).actorType(AuditUserType.ADMIN)
        .action("BROKER_WITHDRAWAL_BANK_REVEALED").targetType("BROKER_WITHDRAWAL").targetId(id)
        .source(AuditSource.ADMIN_UI).build());
    return response;
  }

  public BrokerWithdrawalResponse pay(String adminId, String id, BrokerWithdrawalPayRequest request) {
    String utr = request == null || request.getUtr() == null ? "" : request.getUtr().trim().toUpperCase(Locale.ROOT);
    if (!UTR.matcher(utr).matches()) {
      throw new ValidationException("UTR must be 6 to 40 letters or digits");
    }
    String note = request.getNote();
    BrokerWithdrawal done = decide(id, () -> {
      BrokerWithdrawal w;
      try {
        w = writer.markPaid(id, utr, adminId, clock.instant());
      } catch (DuplicateKeyException e) {
        throw new ValidationException("This UTR is already recorded on another withdrawal");
      }
      return w == null ? null : followUp(w, BrokerRowKind.WITHDRAWAL_PAID, adminId, note);
    });
    auditService.record(AuditEntry.builder().actorUserId(adminId).actorType(AuditUserType.ADMIN)
        .action("BROKER_WITHDRAWAL_PAID").targetType("BROKER_WITHDRAWAL").targetId(id)
        .reason(StringUtils.hasText(note) ? "UTR " + utr + ": " + note.trim() : "UTR " + utr)
        .source(AuditSource.ADMIN_UI).build());
    brokerDirectory.notify(done.getBrokerId(), "Your withdrawal was paid",
        "Your withdrawal of Rs " + done.getNetPayable() + " was paid. Bank reference (UTR): " + utr + ".");
    return mapper.toResponse(done);
  }

  public BrokerWithdrawalResponse reject(String adminId, String id, String reason) {
    if (!StringUtils.hasText(reason)) {
      throw new ValidationException("A reason is required to reject a withdrawal");
    }
    String why = reason.trim();
    BrokerWithdrawal done = decide(id, () -> {
      BrokerWithdrawal w = writer.markRejected(id, why, adminId, clock.instant());
      return w == null ? null : followUp(w, BrokerRowKind.WITHDRAWAL_RELEASED, adminId, why);
    });
    auditService.record(AuditEntry.builder().actorUserId(adminId).actorType(AuditUserType.ADMIN)
        .action("BROKER_WITHDRAWAL_REJECTED").targetType("BROKER_WITHDRAWAL").targetId(id).reason(why)
        .source(AuditSource.ADMIN_UI).build());
    brokerDirectory.notify(done.getBrokerId(), "Your withdrawal was rejected",
        "Your withdrawal of Rs " + done.getAmount() + " was rejected: " + why
            + ". The amount is back in your available balance.");
    return mapper.toResponse(done);
  }

  private BrokerWithdrawal decide(String id, Supplier<BrokerWithdrawal> work) {
    BrokerWithdrawal done;
    try {
      done = mongoTx.run(MongoTx.BROKER_WITHDRAWAL, id, work);
    } catch (DuplicateKeyException e) {
      throw new ValidationException(ALREADY_DECIDED);
    }
    if (done == null) {
      throw new ValidationException(ALREADY_DECIDED);
    }
    return done;
  }

  /** The decision's ledger row on the hold: positive, equal to the held amount. Returns the request. */
  private BrokerWithdrawal followUp(BrokerWithdrawal w, BrokerRowKind kind, String adminId, String note) {
    Instant now = clock.instant();
    ledger.insert(BrokerLedgerRow.builder().brokerId(w.getBrokerId()).kind(kind).amount(w.getAmount())
        .refRowId(w.getHoldRowId()).step(BrokerLedgerRow.STEP_WITHDRAWAL_DECISION)
        .note(StringUtils.hasText(note) ? note.trim() : null).createdAt(now)
        .createdByType(BrokerLedgerRow.ACTOR_ADMIN).createdById(adminId).build());
    return w;
  }
}
