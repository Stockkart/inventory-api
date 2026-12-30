package com.inventory.product.service.vertical;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.validation.IdempotencyKeys;
import com.inventory.documentservice.api.KotDocument;
import com.inventory.documentservice.api.KotDocuments;
import com.inventory.documentservice.api.KotStamp;
import com.inventory.pluginengine.PluginRegistry;
import com.inventory.pluginengine.kot.CafeKotPort;
import com.inventory.pluginengine.kot.CafeKotTicket;
import com.inventory.pluginengine.kot.CafeKotTicketLine;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.utils.FinancialYear;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Cafe cart-punch orchestration: turns the Sell cart's unsent quantity into kitchen tickets,
 * renders one ticket's document, and reprints one.
 *
 * <p>This service creates and returns tickets. It never prints — the frontend fetches the
 * document and does that.
 *
 * <p>This service never prints — the frontend fetches the document and does that.
 *
 * <p>The ticket entities live in the cafe plugin and are reached through {@link CafeKotPort},
 * which {@code core/product} does not implement. This class adds the one thing the plugin cannot
 * see: PDF rendering, because {@code plugins/cafe} does not depend on {@code core/documentservice}.
 */
@Slf4j
@Service
public class CafeKotService {

  private static final String VERTICAL_ID = "cafe";
  private static final DateTimeFormatter PRINTED_AT = DateTimeFormatter.ofPattern("dd/MM HH:mm");

  private final PluginRegistry pluginRegistry;
  private final KotDocuments kotDocuments;
  private final ShopRepository shopRepository;
  private final PurchaseRepository purchaseRepository;
  private final CafeCounterOrders counterOrders;

  private final Clock clock;

  @Autowired
  public CafeKotService(
      PluginRegistry pluginRegistry,
      KotDocuments kotDocuments,
      ShopRepository shopRepository,
      PurchaseRepository purchaseRepository,
      CafeCounterOrders counterOrders) {
    this(
        pluginRegistry,
        kotDocuments,
        shopRepository,
        purchaseRepository,
        counterOrders,
        Clock.systemUTC());
  }

  /** Test-only: inject a fixed clock for the printed time. Its zone is ignored. */
  CafeKotService(
      PluginRegistry pluginRegistry,
      KotDocuments kotDocuments,
      ShopRepository shopRepository,
      PurchaseRepository purchaseRepository,
      CafeCounterOrders counterOrders,
      Clock clock) {
    this.clock = clock;
    this.pluginRegistry = pluginRegistry;
    this.kotDocuments = kotDocuments;
    this.shopRepository = shopRepository;
    this.purchaseRepository = purchaseRepository;
    this.counterOrders = counterOrders;
  }

  /** The cafe port, for a shop that is a cafe. Any other shop has no kitchen to send to. */
  private CafeKotPort port(String shopId) {
    boolean cafe =
        shopRepository
            .findById(shopId)
            .map(shop -> VERTICAL_ID.equalsIgnoreCase(shop.getVerticalId()))
            .orElse(false);
    if (!cafe) {
      throw new ValidationException("This shop's vertical does not support kitchen tickets");
    }
    return pluginRegistry
        .require(VERTICAL_ID)
        .getCafeKotPort()
        .orElseThrow(
            () -> new ValidationException("This shop's vertical does not support kitchen tickets"));
  }

  /**
   * Punches the cart into kitchen tickets, or replays what an earlier attempt already created.
   *
   * <p>What reaches the kitchen is {@code baseQuantity - kotSentQuantity} per line: every line of
   * a cart that has never been punched, and only the newly added quantity on a later press. A
   * press with nothing new returns an empty list and creates no ticket.
   *
   * @param orderType what the press is for; null means dine in
   */
  public List<CafeKotTicket> punch(
      String shopId, String userId, String purchaseId, String idempotencyKey, CafeOrderType orderType) {
    IdempotencyKeys.require(idempotencyKey);
    CafeKotPort port = port(shopId);
    Purchase bill = requireOpenBill(shopId, purchaseId);
    List<CafeKotTicket> tickets = port.punch(shopId, userId, purchaseId, idempotencyKey, orderType);
    if (bill.getCafeTableGroupId() != null && bill.getCafeTableOrderId() == null) {
      try {
        counterOrders.record(shopId, purchaseId, idempotencyKey);
      } catch (RuntimeException e) {
        // The tickets exist and must still print; only the Cooking list misses this press.
        log.warn("Could not list punch {} of bill {} in Cooking", idempotencyKey, purchaseId, e);
      }
    }
    return tickets;
  }

  /**
   * Only an open bill of this shop can be punched. A settled bill's lines are final -- the punch
   * rewrites them -- and another shop's bill must read as not found, not as forbidden.
   */
  private Purchase requireOpenBill(String shopId, String purchaseId) {
    Purchase bill =
        purchaseRepository
            .findById(purchaseId)
            .filter(p -> shopId.equals(p.getShopId()))
            .orElseThrow(() -> new ResourceNotFoundException("Purchase", "id", purchaseId));
    if (bill.getStatus() != PurchaseStatus.CREATED && bill.getStatus() != PurchaseStatus.PENDING) {
      throw new ValidationException("Only an open bill can be sent to the kitchen");
    }
    return bill;
  }

  /**
   * Every kitchen ticket this bill has issued, newest first.
   *
   * <p>Feeds the Sell screen's "Sent rounds" list, which is the counter's only way back to a
   * round the kitchen never received. No document is rendered here: the list names the rounds so
   * the cashier can pick one, and only pressing Reprint on it puts paper in a kitchen.
   */
  public List<CafeKotTicket> listKots(String shopId, String purchaseId) {
    if (!StringUtils.hasText(purchaseId)) {
      throw new ValidationException("purchaseId is required");
    }
    return port(shopId).listKots(shopId, purchaseId);
  }

  /**
   * Re-issues an already-issued ticket's document for the frontend to fetch and print again.
   * Bumps the ticket's {@code reprintCount} through the port; creates no new ticket. The caller
   * ({@link com.inventory.product.rest.controller.CafeKotController}) has already rejected a
   * blank {@code Idempotency-Key} before this is reached.
   *
   * <p>Renders {@code REPRINT} so a cook cannot mistake the slip for a second order — unless the
   * ticket is already cancelled, in which case it renders {@code CANCELLED} still: that is already
   * unmistakable, and stamping {@code REPRINT} over it would read as a fresh order for a dead
   * ticket, while a second {@code CANCELLED}-of-{@code CANCELLED} stamp would read as a second,
   * unrelated cancellation.
   */
  public byte[] reprint(String shopId, String kotId, String idempotencyKey) {
    CafeKotTicket ticket = port(shopId).reprint(shopId, kotId, idempotencyKey);
    KotStamp stamp = isCancelled(ticket) ? KotStamp.CANCELLED : KotStamp.REPRINT;
    return kotDocuments.pdf(toDocument(ticket, stamp));
  }

  /** The ticket's document. Renders unstamped for an issued ticket, CANCELLED for a voided one. */
  public byte[] kotDocument(String shopId, String kotId) {
    CafeKotTicket ticket =
        port(shopId)
            .findKot(shopId, kotId)
            .orElseThrow(() -> new ResourceNotFoundException("CafeKot", "id", kotId));
    KotStamp stamp = isCancelled(ticket) ? KotStamp.CANCELLED : KotStamp.NONE;
    return kotDocuments.pdf(toDocument(ticket, stamp));
  }

  /**
   * A ticket cancels if its {@code kind} says so, and that is the whole rule — no legacy branch
   * in the document path, as the spec requires.
   *
   * <p>There used to be a second clause for {@code status == "VOIDED"}, left by the retired
   * running-order path. Nothing on this branch writes that status: the only thing that stops food
   * is a punch's negative delta, and every ticket that carries one has {@code kind == CANCEL}.
   */
  private static boolean isCancelled(CafeKotTicket ticket) {
    return "CANCEL".equals(ticket.getKind());
  }

  private KotDocument toDocument(CafeKotTicket ticket, KotStamp stamp) {
    return KotDocument.builder()
        .kotNo(ticket.getKotNo())
        .department(ticket.getDepartment())
        .roundNo(ticket.getRoundNo())
        .tableLabel(ticket.getTableLabel())
        .tokenNo(ticket.getTokenNo())
        .orderType(ticket.getOrderType() == null ? null : ticket.getOrderType().name())
        // Indian time whatever the server's zone: the server runs in UTC, and a ticket punched
        // at 21:12 in the cafe printed 15:42.
        .printedAt(LocalDateTime.ofInstant(clock.instant(), FinancialYear.IST).format(PRINTED_AT))
        .stamp(stamp)
        .items(
            (ticket.getLines() == null ? List.<CafeKotTicketLine>of() : ticket.getLines())
                .stream()
                    .map(line -> new KotDocument.Item(
                            line.getName(), line.getQuantity(), line.getNote(), line.getExtras()))
                    .toList())
        .build();
  }
}
