package com.inventory.product.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.util.TxnIdGenerator;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.credit.api.CreditPartyType;
import com.inventory.product.domain.model.Refund;
import com.inventory.product.domain.model.RefundItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.RefundRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.RefundRequest;
import com.inventory.product.mapper.RefundMapper;
import com.inventory.product.util.MongoEmbeddedReadUtil;
import com.inventory.product.rest.dto.response.RefundListResponse;
import com.inventory.product.rest.dto.response.RefundResponse;
import com.inventory.product.rest.dto.response.RefundSummaryDto;
import com.inventory.product.rest.dto.response.RefundSummaryItemDto;
import com.inventory.product.utils.CreditNoteFigures;
import com.inventory.product.utils.constants.ProductMetricsConstants;
import com.inventory.product.validation.CheckoutValidator;
import com.inventory.product.service.vertical.ShopCapabilityService;
import com.inventory.user.service.CustomerService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Service for processing refunds.
 */
@Service
@Slf4j
@Transactional
public class RefundService {

  @Autowired
  private LoyaltyBillService loyaltyBillService;

  @Autowired
  private PurchaseRepository purchaseRepository;

  @Autowired
  private InventoryRepository inventoryRepository;

  @Autowired
  private RefundRepository refundRepository;

  @Autowired
  private CheckoutValidator checkoutValidator;

  @Autowired
  private RefundMapper refundMapper;

  @Autowired
  private CustomerService customerService;

  @Autowired
  private InvoiceSequenceService invoiceSequenceService;

  @Autowired(required = false)
  private com.inventory.metrics.MetricsWrapper metrics;

  @Autowired(required = false)
  private com.inventory.common.tx.MongoTx mongoTx;

  @Autowired
  private com.inventory.user.domain.repository.CustomerRepository customerRepository;

  @Autowired
  private com.inventory.user.domain.repository.ShopCustomerRepository shopCustomerRepository;

  @Autowired
  private MongoTemplate mongoTemplate;

  @Autowired
  private com.inventory.accounting.api.AccountingFacade accountingFacade;

  @Autowired
  private com.inventory.credit.api.CreditLedger creditLedger;

  @Autowired
  private ShopCapabilityService shopCapabilityService;

  @Autowired
  private ShopRepository shopRepository;

  /**
   * Process refund for a purchase.
   * Validates the purchase, calculates refund amount, and restores inventory.
   *
   * @param request refund request with purchaseId and items to refund
   * @param httpRequest HTTP request containing shopId and userId
   * @return RefundResponse with refund amount and refunded items
   */
  public RefundResponse processRefund(RefundRequest request, HttpServletRequest httpRequest) {
    // one MongoDB transaction: stock back, the refund, the return journal and the due change
    // together or not at all; two refunds of the same bill at once conflict and the second is
    // checked again against what the first refunded
    if (mongoTx != null) {
      return mongoTx.run(com.inventory.common.tx.MongoTx.REFUND, (String) httpRequest.getAttribute("shopId"),
          () -> refund(request, httpRequest));
    }
    return refund(request, httpRequest);
  }

  private RefundResponse refund(RefundRequest request, HttpServletRequest httpRequest) {
    // Get shopId and userId from request attributes
    String shopId = (String) httpRequest.getAttribute("shopId");
    String userId = (String) httpRequest.getAttribute("userId");

    // Validate shopId and userId
    checkoutValidator.validateShopIdAndUserId(shopId, userId);
    shopCapabilityService.requireCustomerReturn(shopId, userId);

    // Validate refund request
    if (request == null) {
      throw new ValidationException("Refund request cannot be null");
    }
    if (!StringUtils.hasText(request.getPurchaseId())) {
      throw new ValidationException("Purchase ID is required");
    }
    if (request.getItems() == null || request.getItems().isEmpty()) {
      throw new ValidationException("Refund items list cannot be empty");
    }

    log.info("Processing refund for purchase ID: {}, shop: {}, user: {}",
        request.getPurchaseId(), shopId, userId);

    try {
      // Find purchase by ID
      Purchase purchase = purchaseRepository.findById(request.getPurchaseId())
          .orElseThrow(() -> new ResourceNotFoundException("Purchase", "id",
              "No purchase found with ID " + request.getPurchaseId()));

      // Verify purchase belongs to the shop
      if (!purchase.getShopId().equals(shopId)) {
        throw new ValidationException("Purchase does not belong to shop " + shopId);
      }

      // Verify purchase status is COMPLETED (can only refund completed purchases)
      if (purchase.getStatus() != PurchaseStatus.COMPLETED) {
        throw new ValidationException("Can only refund completed purchases. Current status: " + purchase.getStatus());
      }

      BillingMode billingMode =
          purchase.getBillingMode() != null ? purchase.getBillingMode() : BillingMode.REGULAR;
      Map<String, Integer> purchasedBaseQuantities = new HashMap<>();
      if (purchase.getItems() != null) {
        for (PurchaseItem purchasedItem : purchase.getItems()) {
          purchasedBaseQuantities.put(
              lineId(purchasedItem),
              purchasedItem.getBaseQuantity() != null ? purchasedItem.getBaseQuantity() : 0);
        }
      }
      Map<String, Integer> priorRefundedBase = priorRefundedBaseByInventory(request.getPurchaseId());

      List<RefundResponse.RefundedItem> refundedItems = new ArrayList<>();
      List<RefundItem> domainRefundItems = new ArrayList<>();
      List<SalesReturnValuation.LineAmounts> lineAmounts = new ArrayList<>();
      // Sales made before #229 never stated the GST inside at-MRP lines; their returns reverse none.
      // The sale taxed a below-MRP line without its own rates at the shop's defaults.
      Shop shop = shopRepository.findById(shopId).orElse(null);
      boolean atMrpGstStated =
          SalesReturnValuation.statedAtMrpGst(
              purchase, shop != null ? shop.getCgst() : null, shop != null ? shop.getSgst() : null);

      int refundedNowBase = 0;
      for (RefundRequest.RefundItem refundItem : request.getItems()) {
        // A stock line is named by its lot, a cooked dish (no lot) by its sellable ref.
        String named = StringUtils.hasText(refundItem.getInventoryId())
            ? refundItem.getInventoryId().trim()
            : (StringUtils.hasText(refundItem.getSellableRef())
                ? refundItem.getSellableRef().trim()
                : null);
        if (named == null) {
          throw new ValidationException("Inventory ID or sellable ref is required for all refund items");
        }
        if (refundItem.getQuantity() == null || refundItem.getQuantity() <= 0) {
          throw new ValidationException(
              "Refund quantity must be greater than 0 for inventory ID: " + named);
        }

        // A row names its line by lot or by sellable ref; the line's own key is the lot when it
        // has one, so a row and the sale it returns always meet on the same key.
        // A row that names its line by lineRef meets exactly that line; a bill can hold two of one dish.
        boolean byLineRef = StringUtils.hasText(refundItem.getLineRef());
        PurchaseItem purchaseItem =
            purchase.getItems().stream()
                .filter(
                    item ->
                        byLineRef
                            ? refundItem.getLineRef().trim().equals(item.getLineRef())
                            : named.equals(lineKey(item)) || named.equals(item.getSellableRef()))
                .findFirst()
                .orElseThrow(
                    () ->
                        new ValidationException(
                            "Item with inventory ID "
                                + named
                                + " was not found in purchase "
                                + request.getPurchaseId()));
        String key = lineKey(purchaseItem);
        String lineId = lineId(purchaseItem);
        Integer purchasedBaseQty = purchasedBaseQuantities.get(lineId);
        String lotId = purchaseItem.getInventoryId();

        int refundBaseQuantity = getRefundBaseQuantity(purchaseItem, refundItem.getQuantity());
        int alreadyRefunded = priorRefundedBase.getOrDefault(lineId, 0);
        if (alreadyRefunded + refundBaseQuantity > purchasedBaseQty) {
          throw new ValidationException(
              "Refund quantity exceeds remaining purchased quantity for inventory ID: " + key);
        }
        refundedNowBase += refundBaseQuantity;

        // What earlier returns (and earlier rows of this one) took back, so a line returned in
        // pieces reverses in total the GST the sale stated.
        SalesReturnValuation.LineAmounts amounts =
            SalesReturnValuation.lineAmounts(
                purchaseItem, refundBaseQuantity, refundItem.getQuantity(), billingMode,
                Boolean.TRUE.equals(purchase.getInterstate()), atMrpGstStated, alreadyRefunded);
        priorRefundedBase.merge(lineId, refundBaseQuantity, Integer::sum);

        // A cooked dish has no lot: the credit note and the GST reversal happen, nothing restocks.
        if (lotId != null) {
          restoreInventoryForRefund(lotId, refundBaseQuantity, shopId);
        }

        BigDecimal priceToRetail =
            purchaseItem.getPriceToRetail() != null ? purchaseItem.getPriceToRetail() : BigDecimal.ZERO;

        RefundResponse.RefundedItem refundedItem = new RefundResponse.RefundedItem();
        refundedItem.setInventoryId(lotId);
        refundedItem.setSellableRef(lotId == null ? key : null);
        refundedItem.setLineRef(purchaseItem.getLineRef());
        refundedItem.setName(purchaseItem.getName());
        refundedItem.setQuantity(refundItem.getQuantity());
        refundedItem.setPriceToRetail(priceToRetail);
        refundedItem.setItemRefundAmount(amounts.lineTotal());
        refundedItems.add(refundedItem);

        RefundItem domainItem = new RefundItem();
        domainItem.setInventoryId(lotId);
        domainItem.setSellableRef(lotId == null ? key : null);
        domainItem.setLineRef(purchaseItem.getLineRef());
        domainItem.setName(purchaseItem.getName());
        domainItem.setExtras(purchaseItem.extraNames());
        domainItem.setQuantity(refundItem.getQuantity());
        domainItem.setPriceToRetail(priceToRetail);
        domainItem.setItemRefundAmount(amounts.lineTotal());
        domainItem.setTaxableValue(amounts.taxable());
        domainItem.setCgstAmount(amounts.cgst());
        domainItem.setSgstAmount(amounts.sgst());
        domainItem.setIgstAmount(amounts.igst());
        domainItem.setCogsAmount(amounts.cogs());
        domainItem.setLineReturnTotal(amounts.lineTotal());
        // The note states the supply it credits in the invoice's own terms.
        domainItem.setMaximumRetailPrice(purchaseItem.getMaximumRetailPrice());
        domainItem.setSaleAdditionalDiscount(purchaseItem.getSaleAdditionalDiscount());
        domainItem.setSgst(purchaseItem.getSgst());
        domainItem.setCgst(purchaseItem.getCgst());
        domainItem.setSchemeType(purchaseItem.getSchemeType());
        domainItem.setSchemePayFor(purchaseItem.getSchemePayFor());
        domainItem.setSchemeFree(purchaseItem.getSchemeFree());
        domainItem.setSchemePercentage(purchaseItem.getSchemePercentage());
        domainRefundItems.add(domainItem);
        lineAmounts.add(amounts);
      }

      SalesReturnValuation.AmountTotals totals = SalesReturnValuation.aggregate(lineAmounts);
      ReturnPaymentBreakdown.Result tender =
          ReturnPaymentBreakdown.resolve(
              totals.returnTotal(),
              request.getPaymentMethod(),
              request.getCashAmount(),
              request.getOnlineAmount(),
              request.getCreditAmount());

      Refund refund = new Refund();
      refund.setPurchaseId(request.getPurchaseId());
      refund.setShopId(shopId);
      refund.setUserId(userId);
      refund.setTxnId(TxnIdGenerator.newId());
      refund.setCreditNoteNo(invoiceSequenceService.getNextCreditNoteNo(shopId));
      refund.setRefundedItems(domainRefundItems);
      refund.setRefundAmount(totals.returnTotal());
      refund.setTaxableTotal(totals.taxableTotal());
      refund.setCgstAmount(totals.cgstTotal());
      refund.setSgstAmount(totals.sgstTotal());
      refund.setIgstAmount(totals.igstTotal());
      refund.setInterstate(Boolean.TRUE.equals(purchase.getInterstate()));
      refund.setCogsTotal(totals.cogsTotal());
      refund.setRoundOff(totals.roundOff());
      refund.setCustomerId(purchase.getCustomerId());
      refund.setRefundCash(tender.refundCash());
      refund.setRefundOnline(tender.refundOnline());
      refund.setRefundToCredit(tender.refundToCredit());
      refund.setPaymentMethod(tender.paymentMethod());
      refund.setTotalItemsRefunded(refundedItems.size());
      refund.setReason(request.getReason());
      refund.setCreatedAt(Instant.now());
      refund.setUpdatedAt(Instant.now());

      refund = refundRepository.save(refund);
      if (loyaltyBillService != null) {
        loyaltyBillService.takeBack(shopId, purchase, refund.getId(), totals.returnTotal(),
            isFullyReturned(purchasedBaseQuantities, priorRefundedBase, refundedNowBase));
      }

      postAccountingAndCreditForRefund(refund, purchase, totals, shopId, userId);

      log.info("Refund saved with credit note {} (id {}) for purchase ID: {}",
          refund.getCreditNoteNo(), refund.getId(), request.getPurchaseId());

      BigDecimal roundedAmount = totals.returnTotal();
      RefundResponse response =
          refundMapper.toRefundResponse(
              refund.getId(),
              refund.getCreditNoteNo(),
              request.getPurchaseId(),
              refundedItems,
              roundedAmount,
              refund.getCreatedAt());

      log.info(
          "Refund processed successfully for purchase ID: {}. Total refund amount: {}, Items refunded: {}",
          request.getPurchaseId(),
          roundedAmount,
          refundedItems.size());

      if (metrics != null) {
        // counted once, and only if the refund is saved
        com.inventory.common.tx.MongoTx.afterCommit(() -> {
          metrics.record(
              ProductMetricsConstants.REFUNDS_TOTAL, 1, "module", ProductMetricsConstants.MODULE);
          if (roundedAmount.compareTo(BigDecimal.ZERO) > 0) {
            metrics.record(
                ProductMetricsConstants.REFUND_AMOUNT,
                roundedAmount.doubleValue(),
                "module",
                ProductMetricsConstants.MODULE);
          }
        });
      }

      return response;

    } catch (ValidationException | ResourceNotFoundException e) {
      log.warn("Refund processing failed: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error during refund processing for shop: {}, user: {}", shopId, userId, e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR,
          "Error processing refund: " + e.getMessage(), e);
    } catch (Exception e) {
      log.error("Unexpected error during refund processing for shop: {}, user: {}", shopId, userId, e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR,
          "An unexpected error occurred during refund processing: " + e.getMessage(), e);
    }
  }

  /**
   * Restore inventory for refunded items.
   * Increases currentCount and decreases soldCount.
   *
   * @param inventoryId the inventory ID to restore
   * @param quantity the quantity to restore
   * @param shopId the shop ID for validation
   */
  private void restoreInventoryForRefund(String inventoryId, Integer baseQuantity, String shopId) {
    // Find inventory by ID
    Inventory inventory = inventoryRepository.findById(inventoryId)
        .orElseThrow(() -> new ResourceNotFoundException("Inventory", "id",
            "Inventory not found with ID: " + inventoryId));

    // Verify inventory belongs to the same shop
    if (!shopId.equals(inventory.getShopId())) {
      throw new ValidationException("Inventory " + inventoryId +
          " does not belong to shop " + shopId);
    }

    // Get current values (handle nulls)
    int currentCount = getCurrentBaseCount(inventory);
    int soldCount = getSoldBaseCount(inventory);
    BigDecimal currentDisplayCount = getCurrentDisplayCount(inventory);
    BigDecimal soldDisplayCount = getSoldDisplayCount(inventory);
    BigDecimal displayQuantity = toDisplayQuantity(baseQuantity, inventory);

    // Validate soldCount is sufficient
    if (soldCount < baseQuantity) {
      throw new ValidationException("Cannot refund quantity " + baseQuantity +
          " for inventory " + inventoryId + ". Only " + soldCount + " items were sold.");
    }

    // Restore inventory counts (reverse of purchase completion)
    inventory.setCurrentCount(currentDisplayCount.add(displayQuantity).setScale(4, RoundingMode.HALF_UP));
    inventory.setSoldCount(soldDisplayCount.subtract(displayQuantity).setScale(4, RoundingMode.HALF_UP));
    inventory.setCurrentBaseCount(currentCount + baseQuantity);
    inventory.setSoldBaseCount(soldCount - baseQuantity);

    // Save updated inventory
    inventoryRepository.save(inventory);

    log.info("Restored inventory for refund: inventoryId={}, quantity={}, newCurrentCount={}, newSoldCount={}",
        inventoryId, baseQuantity, inventory.getCurrentBaseCount(), inventory.getSoldBaseCount());
  }

  private int getCurrentBaseCount(Inventory inventory) {
    if (inventory.getCurrentBaseCount() != null) {
      return inventory.getCurrentBaseCount();
    }
    if (inventory.getCurrentCount() == null) {
      return 0;
    }
    int factor = getDisplayToBaseFactor(inventory);
    return inventory.getCurrentCount()
        .multiply(BigDecimal.valueOf(factor))
        .setScale(0, RoundingMode.HALF_UP)
        .intValue();
  }

  private int getSoldBaseCount(Inventory inventory) {
    if (inventory.getSoldBaseCount() != null) {
      return inventory.getSoldBaseCount();
    }
    if (inventory.getSoldCount() == null) {
      return 0;
    }
    int factor = getDisplayToBaseFactor(inventory);
    return inventory.getSoldCount()
        .multiply(BigDecimal.valueOf(factor))
        .setScale(0, RoundingMode.HALF_UP)
        .intValue();
  }

  private BigDecimal getCurrentDisplayCount(Inventory inventory) {
    if (inventory.getCurrentCount() != null) {
      return inventory.getCurrentCount();
    }
    return toDisplayQuantity(getCurrentBaseCount(inventory), inventory);
  }

  private BigDecimal getSoldDisplayCount(Inventory inventory) {
    if (inventory.getSoldCount() != null) {
      return inventory.getSoldCount();
    }
    return toDisplayQuantity(getSoldBaseCount(inventory), inventory);
  }

  private BigDecimal toDisplayQuantity(int baseQuantity, Inventory inventory) {
    int factor = getDisplayToBaseFactor(inventory);
    return BigDecimal.valueOf(baseQuantity)
        .divide(BigDecimal.valueOf(factor), 4, RoundingMode.HALF_UP);
  }

  private int getDisplayToBaseFactor(Inventory inventory) {
    if (inventory.getUnitConversions() == null
        || inventory.getUnitConversions().getFactor() == null
        || inventory.getUnitConversions().getFactor() <= 0) {
      return 1;
    }
    return inventory.getUnitConversions().getFactor();
  }

  private void postAccountingAndCreditForRefund(
      Refund refund,
      Purchase purchase,
      SalesReturnValuation.AmountTotals totals,
      String shopId,
      String userId) {
    if (accountingFacade != null && refund != null) {
      java.time.LocalDate txnDate =
          refund.getCreatedAt() != null
              ? java.time.LocalDate.ofInstant(refund.getCreatedAt(), java.time.ZoneOffset.UTC)
              : java.time.LocalDate.now();
      com.inventory.accounting.api.SalesReturnPostingRequest req =
          com.inventory.accounting.api.SalesReturnPostingRequest.builder()
              .sourceId(refund.getId())
              .creditNoteNo(refund.getCreditNoteNo())
              .txnDate(txnDate)
              .customerId(refund.getCustomerId())
              .customerDisplayName(resolveCustomerDisplayName(purchase))
              .originalSaleId(purchase.getId())
              .originalInvoiceNo(purchase.getInvoiceNo())
              .taxableRevenue(totals.taxableTotal())
              .outputCgst(totals.cgstTotal())
              .outputSgst(totals.sgstTotal())
              .outputIgst(totals.igstTotal())
              .returnTotal(totals.returnTotal())
              .cogsAmount(totals.cogsTotal())
              .roundOff(totals.roundOff())
              .refundCash(refund.getRefundCash())
              .refundOnline(refund.getRefundOnline())
              .refundToCredit(refund.getRefundToCredit())
              .paymentMethod(refund.getPaymentMethod())
              .build();
      accountingFacade.postSalesReturn(shopId, userId, req);
    }

    if (creditLedger != null
        && refund != null
        && refund.getRefundToCredit() != null
        && refund.getRefundToCredit().signum() > 0
        && StringUtils.hasText(refund.getCustomerId())) {
      creditLedger.recordReturnDueReduction(
          shopId,
          userId,
          CreditPartyType.CUSTOMER,
          refund.getCustomerId().trim(),
          resolveCustomerDisplayName(purchase),
          refund.getRefundToCredit(),
          "REFUND",
          refund.getId(),
          "RETURN:CREDIT:" + refund.getId(),
          "Sales return (credit)"
              + (StringUtils.hasText(refund.getCreditNoteNo())
                  ? " · CN " + refund.getCreditNoteNo().trim()
                  : "")
              + (StringUtils.hasText(purchase.getInvoiceNo())
                  ? " · vs " + purchase.getInvoiceNo().trim()
                  : ""),
          refund.getCreatedAt() != null
              ? java.time.LocalDate.ofInstant(refund.getCreatedAt(), java.time.ZoneOffset.UTC)
              : java.time.LocalDate.now());
    }
  }

  private String resolveCustomerDisplayName(Purchase purchase) {
    if (purchase == null) {
      return "Customer";
    }
    if (StringUtils.hasText(purchase.getCustomerName())) {
      return purchase.getCustomerName().trim();
    }
    if (!StringUtils.hasText(purchase.getCustomerId())) {
      return "Customer";
    }
    return customerRepository
        .findById(purchase.getCustomerId().trim())
        .map(c -> StringUtils.hasText(c.getName()) ? c.getName().trim() : "Customer")
        .orElse("Customer");
  }

  /** What a sold line is: its stock lot, or for a cooked dish with none its sellable ref. */
  private static String lineKey(PurchaseItem item) {
    String lot = item.getInventoryId();
    return StringUtils.hasText(lot) ? lot : item.getSellableRef();
  }

  /**
   * What tells one line of a bill from another: its own ref when it has one (each QR order adds
   * its lines under its own), else {@link #lineKey}. Returns are counted per this, so two lines of
   * one dish are returned and capped separately.
   */
  private static String lineId(PurchaseItem item) {
    return StringUtils.hasText(item.getLineRef()) ? item.getLineRef() : lineKey(item);
  }

  private Map<String, Integer> priorRefundedBaseByInventory(String purchaseId) {
    Map<String, Integer> out = new HashMap<>();
    if (!StringUtils.hasText(purchaseId)) {
      return out;
    }
    Purchase purchase = purchaseRepository.findById(purchaseId).orElse(null);
    if (purchase == null) {
      return out;
    }
    for (Refund prior : refundRepository.findByPurchaseIdOrderByCreatedAtDesc(purchaseId)) {
      if (prior.getRefundedItems() == null) {
        continue;
      }
      for (RefundItem item : prior.getRefundedItems()) {
        String key =
            StringUtils.hasText(item.getInventoryId()) ? item.getInventoryId() : item.getSellableRef();
        boolean byLineRef = StringUtils.hasText(item.getLineRef());
        if ((!byLineRef && !StringUtils.hasText(key)) || item.getQuantity() == null) {
          continue;
        }
        // A return made before rows carried a lineRef names only the lot or ref: the first line.
        PurchaseItem pi =
            purchase.getItems() == null
                ? null
                : purchase.getItems().stream()
                    .filter(
                        p ->
                            byLineRef
                                ? item.getLineRef().equals(p.getLineRef())
                                : key.equals(lineKey(p)))
                    .findFirst()
                    .orElse(null);
        if (pi == null) {
          continue;
        }
        int base = getRefundBaseQuantity(pi, item.getQuantity());
        out.merge(lineId(pi), base, Integer::sum);
      }
    }
    return out;
  }

  private int getRefundBaseQuantity(PurchaseItem purchaseItem, Integer refundQuantity) {
    int purchasedBaseQuantity = purchaseItem.getBaseQuantity() != null ? purchaseItem.getBaseQuantity() : 0;
    BigDecimal purchasedPricingQuantity = purchaseItem.getQuantity() != null
        ? purchaseItem.getQuantity()
        : BigDecimal.ZERO;
    if (purchasedPricingQuantity.compareTo(BigDecimal.ZERO) <= 0 || purchasedBaseQuantity <= 0) {
      return refundQuantity;
    }
    BigDecimal ratio = BigDecimal.valueOf(purchasedBaseQuantity)
        .divide(purchasedPricingQuantity, 4, RoundingMode.HALF_UP);
    return ratio.multiply(BigDecimal.valueOf(refundQuantity))
        .setScale(0, RoundingMode.HALF_UP)
        .intValue();
  }

  /**
   * Get list of refunds with pagination and search support.
   * Supports searching by invoice number, customer phone, customer ID, and customer email.
   *
   * @param page page number (1-based)
   * @param limit page size
   * @param invoiceNo optional invoice number to search
   * @param customerPhone optional customer phone to search
   * @param customerId optional customer ID to search
   * @param customerEmail optional customer email to search
   * @param httpRequest HTTP request containing shopId
   * @return RefundListResponse with paginated refunds
   */
  @Transactional(readOnly = true)
  public RefundListResponse getRefunds(Integer page, Integer limit, String invoiceNo,
                                       String customerPhone, String customerId, String customerEmail,
                                       HttpServletRequest httpRequest) {
    String shopId = (String) httpRequest.getAttribute("shopId");

    if (!StringUtils.hasText(shopId)) {
      throw new ValidationException("Shop ID is required");
    }

    String userId = (String) httpRequest.getAttribute("userId");
    if (StringUtils.hasText(userId)) {
      shopCapabilityService.requireCustomerReturn(shopId, userId);
    }

    log.info("Getting refunds for shop: {}, page: {}, limit: {}, invoiceNo: {}, customerPhone: {}, customerId: {}, customerEmail: {}",
        shopId, page, limit, invoiceNo, customerPhone, customerId, customerEmail);

    try {
      // Set defaults
      int pageNumber = (page != null && page > 0) ? page - 1 : 0; // Spring Data uses 0-based indexing
      int pageSize = (limit != null && limit > 0) ? limit : 20; // Default limit of 20

      // Validate page size (max 100 to prevent performance issues)
      if (pageSize > 100) {
        pageSize = 100;
        log.warn("Page size exceeded maximum, setting to 100");
      }

      // Create Pageable with sorting by createdAt descending
      Pageable pageable = PageRequest.of(pageNumber, pageSize, Sort.by(Sort.Direction.DESC, "createdAt"));

      Page<Refund> refundPage;
      List<String> purchaseIds = null;

      // If search criteria provided, find matching purchase IDs first
      if (StringUtils.hasText(invoiceNo) || StringUtils.hasText(customerPhone) || 
          StringUtils.hasText(customerId) || StringUtils.hasText(customerEmail)) {
        purchaseIds = findPurchaseIdsBySearchCriteria(shopId, invoiceNo, customerPhone, customerId, customerEmail);

        if (purchaseIds.isEmpty()) {
          return refundMapper.toRefundListResponse(List.of(), pageNumber + 1, pageSize, 0, 0);
        }

        // Find refunds for matching purchase IDs
        refundPage = refundRepository.findByPurchaseIdIn(purchaseIds, pageable);
      } else {
        // No search criteria, get all refunds for the shop
        refundPage = refundRepository.findByShopId(shopId, pageable);
      }

      List<String> refundIdsForRawFallback =
          refundPage.getContent().stream()
              .filter(
                  r ->
                      r.getRefundedItems() == null || r.getRefundedItems().isEmpty())
              .map(Refund::getId)
              .filter(StringUtils::hasText)
              .distinct()
              .collect(Collectors.toList());

      Map<String, Document> rawRefundById =
          MongoEmbeddedReadUtil.documentsByShopAndIds(
              mongoTemplate, "refunds", shopId, refundIdsForRawFallback);

      List<RefundSummaryDto> refundDtos =
          refundPage.getContent().stream()
              .map(r -> toRefundSummaryDto(r, rawRefundById.get(r.getId())))
              .collect(Collectors.toList());

      RefundListResponse response = refundMapper.toRefundListResponse(
          refundDtos, pageNumber + 1, pageSize,
          refundPage.getTotalElements(), refundPage.getTotalPages());

      log.info("Retrieved {} refunds (page {} of {}) for shop: {}",
          refundDtos.size(), pageNumber + 1, refundPage.getTotalPages(), shopId);

      return response;

    } catch (DataAccessException e) {
      log.error("Database error while getting refunds for shop: {}", shopId, e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR,
          "Error getting refunds: " + e.getMessage(), e);
    } catch (Exception e) {
      log.error("Unexpected error while getting refunds for shop: {}", shopId, e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR,
          "An unexpected error occurred while getting refunds: " + e.getMessage(), e);
    }
  }

  /**
   * Find purchase IDs by search criteria (invoice number, customer phone, customer ID, customer email).
   *
   * @param shopId the shop ID
   * @param invoiceNo optional invoice number
   * @param customerPhone optional customer phone
   * @param customerId optional customer ID
   * @param customerEmail optional customer email
   * @return list of purchase IDs matching the criteria
   */
  private List<String> findPurchaseIdsBySearchCriteria(String shopId, String invoiceNo,
                                                        String customerPhone, String customerId, String customerEmail) {
    // If customer phone provided, find customer IDs first
    if (StringUtils.hasText(customerPhone)) {
      java.util.Optional<com.inventory.user.domain.model.Customer> customerOpt =
          customerService.searchCustomerByPhone(customerPhone.trim(), shopId);
      if (customerOpt.isPresent()) {
        String foundCustomerId = customerOpt.get().getId();
        // If customerId was also provided, verify they match
        if (StringUtils.hasText(customerId) && !foundCustomerId.equals(customerId)) {
          // Mismatch, return empty list
          return new ArrayList<>();
        }
        customerId = foundCustomerId; // Use found customer ID
      } else {
        // Customer not found by phone, return empty list
        return new ArrayList<>();
      }
    }

    // If customer email provided, find customer IDs first
    if (StringUtils.hasText(customerEmail)) {
      java.util.Optional<com.inventory.user.domain.model.Customer> customerOpt =
          customerRepository.findByEmail(customerEmail.trim());
      if (customerOpt.isPresent()) {
        com.inventory.user.domain.model.Customer customer = customerOpt.get();
        // Verify customer is linked to the shop
        if (!shopCustomerRepository.existsByShopIdAndCustomerId(shopId, customer.getId())) {
          // Customer not linked to shop, return empty list
          return new ArrayList<>();
        }
        String foundCustomerId = customer.getId();
        // If customerId was also provided, verify they match
        if (StringUtils.hasText(customerId) && !foundCustomerId.equals(customerId)) {
          // Mismatch, return empty list
          return new ArrayList<>();
        }
        customerId = foundCustomerId; // Use found customer ID
      } else {
        // Customer not found by email, return empty list
        return new ArrayList<>();
      }
    }

    // Find the matching bills' ids (only the ids: a regular customer, or the walk-in placeholder,
    // can have thousands of bills, each a full document with its lines; the {shopId, customerId,
    // soldAt} index finds them and only the ids come back)
    String invoice = StringUtils.hasText(invoiceNo) ? invoiceNo.trim() : null;
    String customer = StringUtils.hasText(customerId) ? customerId : null;
    if (invoice == null && customer == null) {
      // No valid search criteria
      return new ArrayList<>();
    }
    return purchaseIdsMatching(shopId, invoice, customer);
  }

  /** Ids of the shop's bills with this invoice number and/or customer (either may be null, not both). */
  List<String> purchaseIdsMatching(String shopId, String invoiceNo, String customerId) {
    Criteria match = Criteria.where("shopId").is(shopId);
    if (invoiceNo != null) {
      match = match.and("invoiceNo").is(invoiceNo);
    }
    if (customerId != null) {
      match = match.and("customerId").is(customerId);
    }
    Query idsOnly = new Query(match);
    idsOnly.fields().include("_id");
    java.util.Set<String> ids = new java.util.LinkedHashSet<>();
    for (Document d : mongoTemplate.find(idsOnly, Document.class, mongoTemplate.getCollectionName(Purchase.class))) {
      Object id = d.get("_id");
      ids.add(id instanceof ObjectId oid ? oid.toHexString() : String.valueOf(id));
    }
    return new ArrayList<>(ids);
  }

  /**
   * Convert Refund entity to RefundSummaryDto.
   *
   * @param refund the refund entity
   * @return RefundSummaryDto
   */
  private RefundSummaryDto toRefundSummaryDto(Refund refund, Document rawFallback) {
    RefundSummaryDto dto = new RefundSummaryDto();
    dto.setRefundId(refund.getId());
    dto.setCreditNoteNo(refund.getCreditNoteNo());
    dto.setPurchaseId(refund.getPurchaseId());
    dto.setRefundAmount(refund.getRefundAmount());
    dto.setTotalItemsRefunded(refund.getTotalItemsRefunded());
    dto.setReason(refund.getReason());
    dto.setCreatedAt(refund.getCreatedAt());
    List<RefundItem> lineItems = resolveRefundedLineItems(refund, rawFallback);
    if (lineItems != null && !lineItems.isEmpty()) {
      dto.setRefundedItems(
          lineItems.stream().map(this::toRefundSummaryItemDto).collect(Collectors.toList()));
    }
    // The same figures the printed credit note states, so history and paper agree.
    CreditNoteFigures.Totals totals = CreditNoteFigures.totals(refund, lineItems);
    dto.setTaxableTotal(totals.taxableTotal());
    dto.setCgstAmount(totals.cgstAmount());
    dto.setSgstAmount(totals.sgstAmount());
    dto.setIgstAmount(totals.igstAmount());
    dto.setTaxTotal(totals.taxTotal());
    dto.setRoundOff(totals.roundOff());
    dto.setInterstate(Boolean.TRUE.equals(refund.getInterstate()));

    // Fetch purchase details to get invoice number and customer info
    purchaseRepository.findById(refund.getPurchaseId()).ifPresent(purchase -> {
      dto.setInvoiceNo(purchase.getInvoiceNo());
      dto.setCustomerId(purchase.getCustomerId());
      dto.setCustomerName(PurchaseCustomerRequests.sanitizedDisplayName(purchase.getCustomerName()));

      if (StringUtils.hasText(purchase.getCustomerId())) {
        customerService.getCustomerById(purchase.getCustomerId()).ifPresent(customer -> {
          if (customer.isGeneralCustomer()) {
            return;
          }
          dto.setCustomerPhone(customer.getPhone());
          String overlay = PurchaseCustomerRequests.sanitizedDisplayName(purchase.getCustomerName());
          dto.setCustomerName(overlay != null ? overlay : customer.getName());
          dto.setCustomerEmail(customer.getEmail());
        });
      }
    });

    return dto;
  }

  private List<RefundItem> resolveRefundedLineItems(Refund refund, Document rawFallback) {
    if (refund.getRefundedItems() != null && !refund.getRefundedItems().isEmpty()) {
      return refund.getRefundedItems();
    }
    return MongoEmbeddedReadUtil.refundLineItems(rawFallback);
  }

  private RefundSummaryItemDto toRefundSummaryItemDto(RefundItem item) {
    RefundSummaryItemDto dto = new RefundSummaryItemDto();
    dto.setInventoryId(item.getInventoryId());
    dto.setSellableRef(item.getSellableRef());
    dto.setLineRef(item.getLineRef());
    dto.setName(item.getName());
    dto.setExtras(item.getExtras());
    dto.setQuantity(item.getQuantity());
    dto.setPriceToRetail(item.getPriceToRetail());
    dto.setItemRefundAmount(item.getItemRefundAmount());
    dto.setMaximumRetailPrice(item.getMaximumRetailPrice());
    dto.setSaleAdditionalDiscount(item.getSaleAdditionalDiscount());
    dto.setSgst(item.getSgst());
    dto.setCgst(item.getCgst());
    dto.setGstRatePct(CreditNoteFigures.lineRatePct(item.getCgst(), item.getSgst()));
    dto.setSchemeType(item.getSchemeType() != null ? item.getSchemeType().name() : null);
    dto.setSchemePayFor(item.getSchemePayFor());
    dto.setSchemeFree(item.getSchemeFree());
    dto.setSchemePercentage(item.getSchemePercentage());
    dto.setTaxableValue(item.getTaxableValue());
    dto.setCgstAmount(item.getCgstAmount());
    dto.setSgstAmount(item.getSgstAmount());
    dto.setIgstAmount(item.getIgstAmount());
    return dto;
  }

  /** Whether every unit sold on the bill is back, counting this return. */
  private static boolean isFullyReturned(Map<String, Integer> sold, Map<String, Integer> before, int now) {
    return before.values().stream().mapToInt(Integer::intValue).sum() + now
        >= sold.values().stream().mapToInt(Integer::intValue).sum();
  }
}

