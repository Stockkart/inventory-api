package com.inventory.product.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.validation.IdempotencyKeys;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.pluginengine.kot.CafeKotTicket;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.rest.dto.request.CafeKotPunchRequest;
import com.inventory.product.rest.dto.request.CafeLineNoteRequest;
import com.inventory.product.rest.dto.response.AddToCartResponse;
import com.inventory.product.rest.dto.response.CafeCounterWaitingResponse;
import com.inventory.product.rest.dto.response.CafeServedResponse;
import com.inventory.product.service.vertical.CafeCounterServing;
import com.inventory.product.service.vertical.CafeRoundPrint;
import com.inventory.product.service.vertical.CafeKotService;
import com.inventory.product.service.vertical.CafeLineNotes;
import com.inventory.product.service.vertical.CafeTableServing;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cafe cart punches, kitchen ticket documents, and reprint.
 *
 * <p>shopId and userId come from request attributes set by the authentication interceptor, never
 * from the body. This controller creates and returns tickets — it does not print; the frontend
 * fetches the document and prints it. Reprint stamps the slip and bumps a count; it does not
 * print either.
 */
@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/api/v1/cafe")
public class CafeKotController {

  private final CafeCounterServing counterServing;
  private final CafeRoundPrint roundPrint;

  private final CafeKotService cafeKotService;
  private final CafeTableServing serving;
  private final CafeLineNotes lineNotes;

  public CafeKotController(
      CafeKotService cafeKotService,
      CafeTableServing serving,
      CafeLineNotes lineNotes,
      CafeCounterServing counterServing,
      CafeRoundPrint roundPrint) {
    this.cafeKotService = cafeKotService;
    this.serving = serving;
    this.lineNotes = lineNotes;
    this.counterServing = counterServing;
    this.roundPrint = roundPrint;
  }

  /** Sets the kitchen note of one line that is not fully sent yet; answers with the bill. */
  @PutMapping("/purchases/{purchaseId}/line-note")
  public ResponseEntity<ApiResponse<AddToCartResponse>> setLineNote(
      @PathVariable String purchaseId,
      @RequestBody CafeLineNoteRequest request,
      HttpServletRequest httpRequest) {
    return ResponseEntity.ok(
        ApiResponse.success(
            lineNotes.set(shopId(httpRequest), userId(httpRequest), purchaseId, request)));
  }

  /**
   * Punches the cart: the Sell screen's Print KOT. Sends the difference between the cart and what
   * the kitchen already has, so a fresh cart sends everything and a later press sends only what
   * was added since. The optional body says dine in or take away; none means dine in.
   *
   * <p>The {@code Idempotency-Key} header is required and rejected here, before the service is
   * touched — this is the call that reaches a kitchen.
   */
  @PostMapping("/purchases/{purchaseId}/kots")
  public ResponseEntity<ApiResponse<List<CafeKotTicket>>> punch(
      @PathVariable String purchaseId,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestBody(required = false) CafeKotPunchRequest request,
      HttpServletRequest httpRequest) {
    requireIdempotencyKey(idempotencyKey);
    return ResponseEntity.ok(
        ApiResponse.success(
            cafeKotService.punch(
                shopId(httpRequest),
                userId(httpRequest),
                purchaseId,
                idempotencyKey,
                CafeOrderType.orDineIn(request == null ? null : request.getOrderType()))));
  }

  /**
   * Every kitchen ticket this bill has issued, newest first — the Sell screen's "Sent rounds".
   *
   * <p>No {@code Idempotency-Key}: this reads, it does not reach a kitchen. Punching again cannot
   * stand in for it, because a cart with nothing new owes the kitchen nothing and correctly
   * creates no ticket.
   */
  @GetMapping("/purchases/{purchaseId}/kots")
  public ResponseEntity<ApiResponse<List<CafeKotTicket>>> listKots(
      @PathVariable String purchaseId, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(
        ApiResponse.success(cafeKotService.listKots(shopId(httpRequest), purchaseId)));
  }

  @GetMapping("/kots/{kotId}/document")
  public ResponseEntity<byte[]> kotDocument(
      @PathVariable String kotId, HttpServletRequest httpRequest) {
    byte[] bytes = cafeKotService.kotDocument(shopId(httpRequest), kotId);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_PDF);
    headers.setContentDispositionFormData("attachment", "kot_" + kotId + ".pdf");
    headers.setContentLength(bytes.length);
    return ResponseEntity.ok().headers(headers).body(bytes);
  }

  /**
   * Reprints an already-issued ticket's document: bumps its reprint count and renders it stamped
   * so a cook reading it cannot mistake it for a second order. Creates no new ticket. Requires a
   * non-blank {@code Idempotency-Key} — this reaches a kitchen the same way a flush does —
   * rejected here, before the service (and the port) is touched at all.
   *
   * <p>An ordinary document fetch ({@link #kotDocument}) of the same ticket renders unstamped (or
   * {@code CANCELLED}); only a reprint request renders {@code REPRINT}.
   */
  @PostMapping("/kots/{kotId}/reprint")
  public ResponseEntity<byte[]> reprint(
      @PathVariable String kotId,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
      HttpServletRequest httpRequest) {
    requireIdempotencyKey(idempotencyKey);
    byte[] bytes = cafeKotService.reprint(shopId(httpRequest), kotId, idempotencyKey);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_PDF);
    headers.setContentDispositionFormData("attachment", "kot_" + kotId + "_reprint.pdf");
    headers.setContentLength(bytes.length);
    return ResponseEntity.ok().headers(headers).body(bytes);
  }

  /**
   * Served: marks every kitchen round of the party's open bill and every phone order of theirs
   * still in the kitchen (cafe-dine-in-ux F3, F4). Anyone who can send a ticket can mark it. The
   * {@code Idempotency-Key} header is required: a retry of a press marks nothing again, even a
   * round sent in between.
   */
  @PostMapping("/table-groups/{groupId}/served")
  public ResponseEntity<ApiResponse<CafeServedResponse>> served(
      @PathVariable String groupId,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      HttpServletRequest httpRequest) {
    requireIdempotencyKey(idempotencyKey);
    return ResponseEntity.ok(
        ApiResponse.success(
            serving.served(shopId(httpRequest), userId(httpRequest), groupId, idempotencyKey)));
  }

  /** "Not served yet": takes back the party's last Served press. {@code Idempotency-Key} required. */
  @DeleteMapping("/table-groups/{groupId}/served")
  public ResponseEntity<ApiResponse<CafeServedResponse>> notServed(
      @PathVariable String groupId,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      HttpServletRequest httpRequest) {
    requireIdempotencyKey(idempotencyKey);
    return ResponseEntity.ok(
        ApiResponse.success(serving.notServed(shopId(httpRequest), groupId, idempotencyKey)));
  }

  /**
   * Send & pay on paper (cafe-dine-in-ux I9): the given tickets of this bill, then the paid bill,
   * as one PDF. A read of documents already made: no Idempotency-Key, nothing is sent again.
   */
  @PostMapping("/purchases/{purchaseId}/print")
  public ResponseEntity<byte[]> printRound(
      @PathVariable String purchaseId,
      @RequestParam(required = false) List<String> kotIds,
      @RequestParam(defaultValue = "true") boolean bill,
      HttpServletRequest httpRequest) {
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_PDF)
        .body(roundPrint.print(shopId(httpRequest), purchaseId, kotIds, bill));
  }

  /**
   * The counter's paid tokens still waiting for food today (cafe-dine-in-ux I8): a counter bill
   * leaves the open bills when it is paid, so the Counter screen lists these until Served.
   */
  @GetMapping("/counter/waiting")
  public ResponseEntity<ApiResponse<List<CafeCounterWaitingResponse>>> counterWaiting(
      HttpServletRequest httpRequest) {
    return ResponseEntity.ok(
        ApiResponse.success(counterServing.waiting(shopId(httpRequest), Instant.now())));
  }

  /** Served on a counter bill: marks every round of it still with the kitchen. Safe to repeat. */
  @PostMapping("/counter/{purchaseId}/served")
  public ResponseEntity<ApiResponse<CafeServedResponse>> counterServed(
      @PathVariable String purchaseId, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(
        ApiResponse.success(
            counterServing.served(shopId(httpRequest), userId(httpRequest), purchaseId)));
  }

  /** "Not served yet" on a counter bill: takes back its last Served press. */
  @DeleteMapping("/counter/{purchaseId}/served")
  public ResponseEntity<ApiResponse<CafeServedResponse>> counterNotServed(
      @PathVariable String purchaseId, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(
        ApiResponse.success(counterServing.notServed(shopId(httpRequest), purchaseId)));
  }

  static void requireIdempotencyKey(String idempotencyKey) {
    IdempotencyKeys.require(idempotencyKey);
  }

  private static String shopId(HttpServletRequest httpRequest) {
    return (String) httpRequest.getAttribute("shopId");
  }

  private static String userId(HttpServletRequest httpRequest) {
    return (String) httpRequest.getAttribute("userId");
  }
}
