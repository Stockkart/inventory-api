package com.inventory.common.tx;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.mongodb.MongoException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Real MongoDB transactions for the flows that must be all-or-nothing (a bill, a refund, a vendor
 * invoice, a credit settlement): every write in {@link #run} commits together or not at all.
 *
 * <p>Opt-in by call, not by annotation. {@code @Transactional} stays a no-op in this code base
 * (AGENTS.md P8): no transaction manager is a bean, so switching on the ~200 annotations at once
 * (read-only ones included, which would put minute-long reports inside a transaction MongoDB
 * aborts after 60 s) cannot happen by accident. Repository and {@code MongoTemplate} calls made
 * inside {@link #run} on this thread join the transaction, raw {@code getCollection()} calls
 * included (Spring binds the session to the database it hands out).
 *
 * <p>One shop at a time: every money flow of a shop writes the same few documents (its Cash and
 * Sales accounts, invoice counter, month's usage), and MongoDB lets only one open transaction
 * write a document. Run side by side, they mostly abort each other (20 bills at once in one shop:
 * 2 completed, 547 attempts lost). So a shop's flows take turns in this container (a fair lock per
 * shop, waiting up to {@code mongo.transactions.shop-wait-ms}, then 503 "busy"); different shops
 * still run in parallel. A waiting request holds its Tomcat thread and no database connection.
 *
 * <p>Write conflicts that still happen (another container, or a flow not run through here) make
 * MongoDB abort one transaction with {@code TransientTransactionError}. The whole flow is then run
 * again from its first read, up to {@code mongo.transactions.max-attempts} times, with a short
 * random back-off. The flow must therefore only change the database (and
 * local objects) inside the callback; anything that leaves the process (an SSE push, a metric, an
 * email) goes through {@link #afterCommit} so it happens once, and only if the data was saved.
 *
 * <p>{@code mongo.transactions.enabled=false} runs the same callbacks without a transaction (the
 * behaviour before), as a quick way back.
 */
@Slf4j
@Component
public class MongoTx {

  static final String TRANSIENT = MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL;

  /** Flow names (logs, and the {@code flow} tag of {@code inventory_tx_total}). */
  public static final String BILL_COMPLETE = "bill_complete";
  public static final String REFUND = "refund";
  public static final String VENDOR_INVOICE = "vendor_invoice";
  public static final String VENDOR_RETURN = "vendor_return";
  public static final String CREDIT_CHARGE = "credit_charge";
  public static final String CREDIT_SETTLEMENT = "credit_settlement";
  /** Approval of a worker's join or link request (worker-app design DD12): request, account, employee, membership. */
  public static final String WORKER_JOIN_APPROVE = "worker_join_approve";
  /** Approving a worker's request to cancel approved leave: the leave and the re-derived days together. */
  public static final String LEAVE_CANCEL_APPROVE = "leave_cancel_approve";
  /** Approving a worker's profile change: the request, the account and the employee together. */
  public static final String PROFILE_CHANGE_APPROVE = "profile_change_approve";
  /** A plan wallet change: balances and its ledger row together. */
  public static final String WALLET = "wallet";
  /** A referral reward recorded against its referrer's cap. */
  public static final String REFERRAL_REWARD = "referral_reward";
  /** Granting the plan a paid order bought: transaction row, shop plan fields, subscription. */
  public static final String PLAN_GRANT = "plan_grant";
  /** Moving a broker: its parent, the ancestor lists of its whole branch and the rule changes together. */
  public static final String BROKER_MOVE = "broker_move";
  /** A broker sale: the shop's broker link and every broker's ledger rows together. */
  public static final String BROKER_SALE = "broker_sale";
  /** An admin's decision on a held self-sale: one follow-up row per held row of the order, together. */
  public static final String BROKER_REVIEW = "broker_review";
  /** A withdrawal request or its decision: the hold/paid/released ledger row and the request together. */
  public static final String BROKER_WITHDRAWAL = "broker_withdrawal";
  /** Deciding a broker's bank change: the decision and the new bank details together. */
  public static final String BROKER_BANK_CHANGE = "broker_bank_change";
  /** Taking back a sold order's broker rows after a lost chargeback or an exceptional refund. */
  public static final String BROKER_REVERSAL = "broker_reversal";
  /** A cafe bill's recipe use: its consumption record, the ingredient lots and the bill's mark together. */
  public static final String RECIPE_DEDUCTION = "recipe_deduction";
  /** Ingredient thrown away: its waste record and the lots it came off together. */
  public static final String CAFE_WASTE = "throw_away";
  /** A stock count: its record and every lot it moved together. */
  public static final String STOCK_COUNT = "stock_count";
  public static final List<String> FLOWS = List.of(
      BILL_COMPLETE, REFUND, VENDOR_INVOICE, VENDOR_RETURN, CREDIT_CHARGE, CREDIT_SETTLEMENT,
      WORKER_JOIN_APPROVE, LEAVE_CANCEL_APPROVE, PROFILE_CHANGE_APPROVE, WALLET, REFERRAL_REWARD, PLAN_GRANT, BROKER_MOVE, BROKER_SALE, BROKER_REVIEW,
      BROKER_WITHDRAWAL, BROKER_REVERSAL, BROKER_BANK_CHANGE, RECIPE_DEDUCTION, CAFE_WASTE, STOCK_COUNT);

  private final boolean enabled;
  private final int maxAttempts;
  private final long shopWaitMs;
  private final TransactionTemplate template;
  private final Map<String, Counts> counts = new ConcurrentHashMap<>();
  /** One lock per shop: a shop's money flows take turns in this container (see the class note). */
  private final Map<String, ReentrantLock> shopLocks = new ConcurrentHashMap<>();

  /**
   * Set when a MongoDB command on this thread failed with {@code TransientTransactionError} (see
   * {@link #noteCommandFailure}). Some services catch a database error and throw a new one
   * without its cause; the transaction is aborted all the same and must be run again.
   */
  private static final ThreadLocal<Boolean> TRANSIENT_SEEN = new ThreadLocal<>();

  /** Per flow: committed, retried (an attempt ended in a write conflict), failed, busy (no turn in time). */
  public static final class Counts {
    public final AtomicLong committed = new AtomicLong();
    public final AtomicLong retried = new AtomicLong();
    public final AtomicLong failed = new AtomicLong();
    public final AtomicLong busy = new AtomicLong();
  }

  @Autowired
  public MongoTx(
      MongoDatabaseFactory factory,
      @Value("${mongo.transactions.enabled:true}") boolean enabled,
      @Value("${mongo.transactions.max-attempts:5}") int maxAttempts,
      @Value("${mongo.transactions.max-commit-attempts:3}") int maxCommitAttempts,
      @Value("${mongo.transactions.shop-wait-ms:15000}") long shopWaitMs) {
    this(new TransactionTemplate(new RetryingCommitMongoTransactionManager(factory, maxCommitAttempts)),
        enabled, maxAttempts, shopWaitMs);
  }

  /** For tests: any template that runs the callback (and decides how a transaction is made). */
  MongoTx(TransactionTemplate template, boolean enabled, int maxAttempts, long shopWaitMs) {
    this.enabled = enabled;
    this.maxAttempts = Math.max(1, maxAttempts);
    this.shopWaitMs = Math.max(0, shopWaitMs);
    this.template = template;
    this.template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
    log.info("[tx] MongoDB transactions {} (max {} attempts per flow, a shop's flows wait up to {} ms for their turn)",
        enabled ? "on" : "OFF", this.maxAttempts, this.shopWaitMs);
  }

  /**
   * Runs {@code work} for shop {@code shopId} in one transaction named {@code flow} (for logs and
   * metrics), after the shop's other money flows in this container (one at a time per shop). Inside
   * another {@code run} it simply joins that transaction (the outer one holds the turn and retries).
   *
   * @throws BaseException {@code SERVICE_BUSY} (503) when the shop's turn does not come within
   *     {@code mongo.transactions.shop-wait-ms}; nothing was changed
   */
  public <T> T run(String flow, String shopId, Supplier<T> work) {
    if (!enabled) {
      return work.get();
    }
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      return work.get();
    }
    Counts c = counts(flow);
    ReentrantLock turn = shopLocks.computeIfAbsent(shopId == null ? "" : shopId, k -> new ReentrantLock(true));
    boolean mine;
    try {
      mine = turn.tryLock(shopWaitMs, TimeUnit.MILLISECONDS);
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
      mine = false;
    }
    if (!mine) {
      c.busy.incrementAndGet();
      log.warn("[tx] {}: shop {} had {} flows waiting; no turn within {} ms", flow, shopId, turn.getQueueLength(), shopWaitMs);
      throw new BaseException(ErrorCode.SERVICE_BUSY, ErrorCode.SERVICE_BUSY.getMessage());
    }
    try {
      return attempts(flow, c, work);
    } finally {
      turn.unlock();
    }
  }

  private <T> T attempts(String flow, Counts c, Supplier<T> work) {
    for (int attempt = 1; ; attempt++) {
      TRANSIENT_SEEN.remove();
      try {
        T result = template.execute(status -> work.get());
        c.committed.incrementAndGet();
        return result;
      } catch (RuntimeException e) {
        boolean transientError = hasLabel(e, TRANSIENT) || Boolean.TRUE.equals(TRANSIENT_SEEN.get());
        if (attempt < maxAttempts && transientError) {
          c.retried.incrementAndGet();
          log.info("[tx] {}: write conflict, attempt {} of {} again: {}", flow, attempt + 1, maxAttempts, rootMessage(e));
          backOff(attempt);
          continue;
        }
        c.failed.incrementAndGet();
        throw e;
      } finally {
        TRANSIENT_SEEN.remove();
      }
    }
  }

  /**
   * Called by the driver's command listener (on the thread that ran the command) for every failed
   * command; remembers a {@code TransientTransactionError} for {@link #run}.
   */
  public static void noteCommandFailure(Throwable failure) {
    if (failure != null && hasLabel(failure, TRANSIENT)) {
      TRANSIENT_SEEN.set(Boolean.TRUE);
    }
  }

  /** As {@link #run(String, String, Supplier)} for work without a result. */
  public void run(String flow, String shopId, Runnable work) {
    run(flow, shopId, () -> {
      work.run();
      return null;
    });
  }

  /**
   * Runs {@code action} once the current transaction has committed, or now when there is none.
   * Not run if the transaction rolls back or is retried (the retry registers its own).
   */
  public static void afterCommit(Runnable action) {
    if (TransactionSynchronizationManager.isSynchronizationActive()
        && TransactionSynchronizationManager.isActualTransactionActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCommit() {
          try {
            action.run();
          } catch (RuntimeException e) {
            log.error("[tx] after-commit action failed (data is saved): {}", e.getMessage(), e);
          }
        }
      });
    } else {
      action.run();
    }
  }

  /** True while a transaction started by {@link #run} is open on this thread. */
  public static boolean inTransaction() {
    return TransactionSynchronizationManager.isActualTransactionActive();
  }

  public boolean enabled() {
    return enabled;
  }

  /** Counters per flow (for metrics). */
  public Map<String, Counts> counts() {
    return counts;
  }

  private Counts counts(String flow) {
    return counts.computeIfAbsent(flow, k -> new Counts());
  }

  /**
   * True when the error is a write conflict that outlived the retries (or happened outside {@link
   * #run}): the data is unchanged and trying again shortly will work, so it is answered as busy.
   */
  public static boolean isWriteConflict(Throwable e) {
    return hasLabel(e, TRANSIENT);
  }

  /** True when any cause is a MongoDB error carrying {@code label} (services wrap driver errors). */
  static boolean hasLabel(Throwable e, String label) {
    for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
      if (t instanceof MongoException m && m.hasErrorLabel(label)) {
        return true;
      }
    }
    return false;
  }

  private static String rootMessage(Throwable e) {
    Throwable t = e;
    while (t.getCause() != null && t.getCause() != t) {
      t = t.getCause();
    }
    return t.getMessage();
  }

  /** 10, 20, 40, … ms plus up to the same again at random, so two retrying flows drift apart. */
  private static void backOff(int attempt) {
    long base = 10L << Math.min(attempt - 1, 6);
    try {
      Thread.sleep(base + ThreadLocalRandom.current().nextLong(base + 1));
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
    }
  }
}
