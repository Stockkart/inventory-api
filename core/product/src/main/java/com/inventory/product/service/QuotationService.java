package com.inventory.product.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.product.domain.model.DocumentTypes;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.EstimateState;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.mapper.PurchaseMapper;
import com.inventory.product.rest.dto.request.AddToCartRequest;
import com.inventory.product.rest.dto.request.CreateQuotationRequest;
import com.inventory.product.rest.dto.response.AddToCartResponse;
import com.inventory.product.rest.dto.response.QuotationListResponse;
import com.inventory.product.rest.dto.response.QuotationSummaryDto;
import com.inventory.product.util.PurchaseItemRefs;
import com.inventory.product.service.vertical.CafeStockHoldService;
import com.inventory.product.service.vertical.CafeTablePrepaid;
import com.inventory.product.service.vertical.CafeTableSessionEnd;
import com.inventory.product.service.vertical.QuotationCreateOrchestrator;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.utils.constants.ProductMetricsConstants;
import com.inventory.pluginengine.ref.SellableRef;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.service.CustomerService;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/** Open quotations (CREATED purchases) for multi-customer scan-sell. */
@Service
@Slf4j
@RequiredArgsConstructor
public class QuotationService {

  private static final int MAX_OPEN_QUOTATIONS_PER_USER = 30;

  private final PurchaseRepository purchaseRepository;
  private final MongoTemplate mongoTemplate;
  private final PurchaseMapper purchaseMapper;
  private final CustomerService customerService;
  private final QuotationCreateOrchestrator quotationCreateOrchestrator;
  private final MetricsWrapper metrics;
  private final CafeStockHoldService cafeStockHolds;

  /** QR table bills show what the guests prepaid. */
  @Autowired(required = false)
  private CafeTablePrepaid cafePrepaid;

  /** Cancelling a table's shared bill ends its session. */
  @Autowired(required = false)
  private CafeTableSessionEnd cafeSessionEnd;

  @Transactional
  public QuotationListResponse listOpenQuotations(String userId, String shopId) {
    List<Purchase> purchases =
        new ArrayList<>(
            purchaseRepository.findByUserIdAndShopIdAndStatusOrderByUpdatedAtDesc(
                userId, shopId, PurchaseStatus.CREATED));
    // The shop's QR table bills are everyone's: a bill another cashier opened shows here too.
    Set<String> seen = new HashSet<>();
    purchases.forEach(p -> seen.add(p.getId()));
    purchaseRepository
        .findByShopIdAndStatusAndCafeTableGroupIdNotNull(shopId, PurchaseStatus.CREATED)
        .stream()
        .filter(p -> seen.add(p.getId()))
        .forEach(purchases::add);
    purchases =
        purchases.stream().filter(DocumentTypes::isSaleDocument).toList();
    for (Purchase purchase : purchases) {
      if (!StringUtils.hasText(purchase.getTokenNo())) {
        quotationCreateOrchestrator
            .ensureQuotationToken(shopId, purchase.getBusinessType())
            .ifPresent(
                token -> {
                  purchase.setTokenNo(token);
                  // Only the token: the bill may have been sold on since it was read.
                  mongoTemplate.updateFirst(
                      Query.query(Criteria.where("_id").is(purchase.getId()).and("shopId").is(shopId)),
                      new Update().set("tokenNo", token),
                      Purchase.class);
                });
      }
    }
    List<QuotationSummaryDto> summaries = purchases.stream().map(this::toSummary).toList();
    return new QuotationListResponse(summaries);
  }

  @Transactional
  public AddToCartResponse createQuotation(
      CreateQuotationRequest request, String userId, String shopId) {
    validateCreateRequest(request);
    long openCount =
        purchaseRepository
            .findByUserIdAndShopIdAndStatusOrderByUpdatedAtDesc(
                userId, shopId, PurchaseStatus.CREATED)
            .stream()
            .filter(DocumentTypes::isSaleDocument)
            .filter(p -> !isTableBill(p))
            .count();
    if (openCount >= MAX_OPEN_QUOTATIONS_PER_USER) {
      throw new ValidationException(
          "Maximum open quotations reached (" + MAX_OPEN_QUOTATIONS_PER_USER + "). Cancel one to continue.");
    }

    AddToCartRequest cartRequest = toAddToCartRequest(request);
    BillCustomer customer = customerOf(shopId, cartRequest);

    try {
      Purchase purchase =
          purchaseMapper.toPurchaseForCart(
              cartRequest,
              new ArrayList<>(),
              BigDecimal.ZERO,
              BigDecimal.ZERO,
              BigDecimal.ZERO,
              BigDecimal.ZERO,
              shopId,
              userId,
              customer.id(),
              BillingMode.REGULAR);
      purchase.setDocumentType(DocumentType.SALE);
      purchase.setSaleAdditionalDiscountTotal(BigDecimal.ZERO);
      purchase.setSgstAmount(BigDecimal.ZERO);
      purchase.setCgstAmount(BigDecimal.ZERO);
      if (StringUtils.hasText(customer.name())) {
        purchase.setCustomerName(customer.name());
      }
      quotationCreateOrchestrator
          .allocateTokenForNewQuotation(shopId, request.getBusinessType())
          .ifPresent(purchase::setTokenNo);
      purchase = purchaseRepository.save(purchase);
      log.info("Created quotation {} for shop {}", purchase.getId(), shopId);
      metrics.record(
          ProductMetricsConstants.QUOTATIONS_TOTAL,
          1,
          "module",
          ProductMetricsConstants.MODULE);
      return purchaseMapper.toAddToCartResponse(purchase);
    } catch (DataAccessException e) {
      log.error("Database error creating quotation for shop {}", shopId, e);
      throw new BaseException(
          ErrorCode.INTERNAL_SERVER_ERROR, "Error creating quotation: " + e.getMessage(), e);
    }
  }

  @Transactional
  public void cancelQuotation(String purchaseId, String userId, String shopId) {
    Purchase purchase =
        purchaseRepository
            .findByIdAndShopId(purchaseId, shopId)
            .filter(p -> DocumentTypes.isOpenToUser(p, userId))
            .orElseThrow(
                () ->
                    new ResourceNotFoundException(
                        "Quotation", "purchaseId", purchaseId));
    if (DocumentTypes.isEstimate(purchase)) {
      throw new ValidationException("Use discard estimate for estimate documents");
    }
    if (purchase.getStatus() != PurchaseStatus.CREATED) {
      throw new ValidationException("Only open quotations can be cancelled");
    }
    if (cafeSessionEnd != null) {
      cafeSessionEnd.assertCanCancel(purchase);
    }
    // Only the bill that was read: every cart write sets updatedAt, but adds its new lines just before.
    int lines = purchase.getItems() == null ? 0 : purchase.getItems().size();
    Query unchanged =
        Query.query(
            Criteria.where("_id").is(purchaseId)
                .and("shopId").is(shopId)
                .and("status").is(PurchaseStatus.CREATED)
                .and("updatedAt").is(purchase.getUpdatedAt())
                .and("items." + lines).exists(false));
    Update cancel = new Update().set("status", PurchaseStatus.CANCELLED).set("updatedAt", Instant.now());
    if (mongoTemplate.updateFirst(unchanged, cancel, Purchase.class).getMatchedCount() == 0) {
      throw new ValidationException(
          "This bill changed while it was being cancelled. Reload it and try again.");
    }
    log.info("Cancelled quotation {} for shop {}", purchaseId, shopId);
    if (cafeSessionEnd != null) {
      MongoTx.afterCommit(() -> cafeSessionEnd.end(purchase, CafeTableSessionEnd.CANCELLED, userId));
    }
  }

  @Transactional(readOnly = true)
  public AddToCartResponse getQuotation(String purchaseId, String userId, String shopId) {
    Purchase purchase = loadOpenOrPendingQuotation(purchaseId, userId, shopId, true);
    AddToCartResponse response = purchaseMapper.toAddToCartResponse(purchase);
    if (cafePrepaid != null && purchase.getCafeTableGroupId() != null) {
      BigDecimal prepaid = cafePrepaid.forBill(purchase).total();
      response.setPrepaidAmount(prepaid);
      response.setBalanceDue(
          (purchase.getGrandTotal() == null ? BigDecimal.ZERO : purchase.getGrandTotal()).subtract(prepaid));
      response.setAmountToCollect(CafeTablePrepaid.toCollect(purchase.getGrandTotal(), prepaid));
      response.setAmountToReturn(CafeTablePrepaid.toReturn(purchase.getGrandTotal(), prepaid));
    }
    return response;
  }

  /**
   * Resolves the cart to update for upsert. Returns null when a new quotation should be created.
   */
  @Transactional(readOnly = true)
  public Purchase resolveTargetCart(AddToCartRequest request, String userId, String shopId) {
    if (Boolean.TRUE.equals(request.getCreateNewQuotation())) {
      return null;
    }
    if (StringUtils.hasText(request.getPurchaseId())) {
      Purchase purchase =
          purchaseRepository
              .findById(request.getPurchaseId().trim())
              .orElseThrow(
                  () ->
                      new ResourceNotFoundException(
                          "Quotation", "purchaseId", request.getPurchaseId()));
      if (!shopId.equals(purchase.getShopId())) {
        throw new ValidationException("Document does not belong to the authenticated shop");
      }
      if (DocumentTypes.isEstimate(purchase)) {
        if (purchase.getStatus() != PurchaseStatus.CREATED) {
          throw new ValidationException(
              "Cannot modify estimate in status " + purchase.getStatus());
        }
        if (purchase.getEstimateState()
            != com.inventory.product.domain.model.enums.EstimateState.OPEN) {
          throw new ValidationException(
              "Cannot modify estimate in state " + purchase.getEstimateState());
        }
        return purchase;
      }
      if (!DocumentTypes.isOpenToUser(purchase, userId)) {
        throw new ValidationException("Quotation does not belong to the authenticated user");
      }
      if (purchase.getStatus() != PurchaseStatus.CREATED) {
        throw new ValidationException(
            "Cannot modify quotation in status " + purchase.getStatus());
      }
      return purchase;
    }
    List<Purchase> open =
        purchaseRepository.findByUserIdAndShopIdAndStatusOrderByUpdatedAtDesc(
            userId, shopId, PurchaseStatus.CREATED);
    // A table's bill is only ever sold on by its id.
    return open.stream()
        .filter(DocumentTypes::isSaleDocument)
        .filter(p -> !isTableBill(p))
        .findFirst()
        .orElse(null);
  }

  /**
   * Sum of base quantities soft-reserved in other open documents for the shop: CREATED sale
   * quotations and OPEN/LOCKED estimates. Converted/discarded estimates and menu lines do not
   * reserve.
   */
  @Transactional(readOnly = true)
  public Map<String, Integer> quotedBaseQuantitiesByLot(String shopId, String excludePurchaseId) {
    List<Purchase> open =
        purchaseRepository.findByShopIdAndStatus(shopId, PurchaseStatus.CREATED);
    return sumReserved(open, excludePurchaseId, null);
  }

  /**
   * {@link #quotedBaseQuantitiesByLot} for the given lots only: reads just the open documents that
   * hold one of them, and only the line fields the sum needs. Same numbers for those lots; lots not
   * asked for are absent. Search and the cart stock check need a page or a cart of lots, not the
   * whole shop's open quotations (hundreds of documents in a busy shop).
   */
  @Transactional(readOnly = true)
  public Map<String, Integer> quotedBaseQuantitiesForLots(
      String shopId, String excludePurchaseId, Collection<String> lotIds) {
    Map<String, Integer> reserved =
        new HashMap<>(sellReservedBaseQuantitiesForLots(shopId, excludePurchaseId, lotIds));
    // Units a guest's QR order is holding are unavailable to the counter too.
    cafeStockHolds.liveHeldByLot(shopId, lotIds).forEach((lot, held) -> reserved.merge(lot, held, Integer::sum));
    return reserved;
  }

  /**
   * What open Sell documents reserve for these lots, and nothing else. The QR hold claim measures
   * its room against this: it must not see QR holds, which it counts itself, or they would count
   * twice. Everything that shows or checks Available wants {@link #quotedBaseQuantitiesForLots}.
   */
  @Transactional(readOnly = true)
  public Map<String, Integer> sellReservedBaseQuantitiesForLots(
      String shopId, String excludePurchaseId, Collection<String> lotIds) {
    Set<String> lots = new HashSet<>();
    if (lotIds != null) {
      for (String id : lotIds) {
        if (StringUtils.hasText(id)) {
          lots.add(id.trim());
        }
      }
    }
    if (lots.isEmpty()) {
      return Map.of();
    }
    List<String> refs = lots.stream().map(id -> SellableRef.inventory(id).encode()).toList();
    Query query = Query.query(Criteria.where("shopId").is(shopId)
        .and("status").is(PurchaseStatus.CREATED)
        .orOperator(
            Criteria.where("items.stockRef").in(refs),
            Criteria.where("items.sellableRef").in(refs),
            // legacy lines before refs: their lot id in the inventoryId field
            Criteria.where("items.inventoryId").in(lots)));
    query.fields()
        .include("documentType", "estimateState",
            "items.sellMode", "items.sellableRef", "items.stockRef", "items.inventoryId",
            "items.menuItemId", "items.baseQuantity", "items.quantity");
    return sumReserved(mongoTemplate.find(query, Purchase.class), excludePurchaseId, lots);
  }

  /** Base quantities per lot over these open documents; {@code onlyLots} null means every lot. */
  private static Map<String, Integer> sumReserved(
      List<Purchase> open, String excludePurchaseId, Set<String> onlyLots) {
    Map<String, Integer> reserved = new HashMap<>();
    for (Purchase purchase : open) {
      if (excludePurchaseId != null && excludePurchaseId.equals(purchase.getId())) {
        continue;
      }
      if (DocumentTypes.isEstimate(purchase)) {
        EstimateState state = purchase.getEstimateState();
        if (state != EstimateState.OPEN && state != EstimateState.LOCKED) {
          continue;
        }
      }
      if (purchase.getItems() == null) {
        continue;
      }
      for (PurchaseItem item : purchase.getItems()) {
        if ("menu".equalsIgnoreCase(item.getSellMode())) {
          continue;
        }
        PurchaseItemRefs.normalize(item);
        String lotId = PurchaseItemRefs.stockLotId(item);
        if (!StringUtils.hasText(lotId) || (onlyLots != null && !onlyLots.contains(lotId))) {
          continue;
        }
        int baseQty = baseQuantityOrZero(item);
        reserved.merge(lotId, baseQty, Integer::sum);
      }
    }
    return reserved;
  }

  @Transactional(readOnly = true)
  public Optional<AddToCartResponse> findLegacyActiveCart(
      String userId, String shopId, boolean excludeTableBills) {
    // List query — Optional findByStatus throws if more than one PENDING checkout exists.
    List<Purchase> pending =
        purchaseRepository.findByUserIdAndShopIdAndStatusOrderByUpdatedAtDesc(
            userId, shopId, PurchaseStatus.PENDING);
    Optional<Purchase> pendingSale =
        pending.stream()
            .filter(DocumentTypes::isSaleDocument)
            .filter(p -> !excludeTableBills || !isTableBill(p))
            .findFirst();
    if (pendingSale.isPresent()) {
      return pendingSale.map(purchaseMapper::toAddToCartResponse);
    }
    List<Purchase> created =
        purchaseRepository.findByUserIdAndShopIdAndStatusOrderByUpdatedAtDesc(
            userId, shopId, PurchaseStatus.CREATED);
    return created.stream()
        .filter(DocumentTypes::isSaleDocument)
        .filter(p -> !excludeTableBills || !isTableBill(p))
        .findFirst()
        .map(purchaseMapper::toAddToCartResponse);
  }

  /**
   * The bill to read, if this user may. {@code paidTableBillToo}: a cafe table bill that is
   * already paid may be read as well (never written): the table stays taken until Free table, and
   * its order panel and Items view show what the guest paid for instead of an error.
   */
  private Purchase loadOpenOrPendingQuotation(
      String purchaseId, String userId, String shopId, boolean paidTableBillToo) {
    Purchase purchase =
        purchaseRepository
            .findById(purchaseId)
            .orElseThrow(
                () ->
                    new ResourceNotFoundException(
                        "Quotation", "purchaseId", purchaseId));
    if (!shopId.equals(purchase.getShopId())) {
      throw new ValidationException("Document does not belong to the authenticated shop");
    }
    if (DocumentTypes.isEstimate(purchase)) {
      // Estimates are shop-scoped; any shop user may load for print / edit (when OPEN).
      if (purchase.getStatus() != PurchaseStatus.CREATED
          && purchase.getStatus() != PurchaseStatus.CANCELLED) {
        throw new ValidationException(
            "Estimate is not available (status: " + purchase.getStatus() + ")");
      }
      return purchase;
    }
    if (!DocumentTypes.isOpenToUser(purchase, userId)) {
      throw new ValidationException("Quotation does not belong to the authenticated user");
    }
    boolean paidTableBill =
        paidTableBillToo && isTableBill(purchase) && purchase.getStatus() == PurchaseStatus.COMPLETED;
    if (purchase.getStatus() != PurchaseStatus.CREATED
        && purchase.getStatus() != PurchaseStatus.PENDING
        && !paidTableBill) {
      throw new ValidationException(
          "Quotation is not open (status: " + purchase.getStatus() + ")");
    }
    return purchase;
  }

  private QuotationSummaryDto toSummary(Purchase purchase) {
    int itemCount =
        purchase.getItems() != null ? purchase.getItems().size() : 0;
    String phone = null;
    String name = PurchaseCustomerRequests.sanitizedDisplayName(purchase.getCustomerName());
    if (StringUtils.hasText(purchase.getCustomerId())) {
      var customerOpt = customerService.getCustomerById(purchase.getCustomerId());
      if (customerOpt.isPresent()) {
        Customer customer = customerOpt.get();
        if (!customer.isGeneralCustomer()) {
          phone = customer.getPhone();
          if (!StringUtils.hasText(name)) {
            name = customer.getName();
          }
        }
      }
    }
    if (!StringUtils.hasText(name)) {
      name = phone;
    }
    if (!StringUtils.hasText(name)) {
      name = CustomerService.GUEST_CUSTOMER_DISPLAY_NAME;
    }
    return new QuotationSummaryDto(
        purchase.getId(),
        purchase.getStatus(),
        purchase.getCustomerId(),
        name,
        phone,
        purchase.getTokenNo(),
        itemCount,
        purchase.getGrandTotal() != null ? purchase.getGrandTotal() : BigDecimal.ZERO,
        purchase.getCreatedAt(),
        purchase.getUpdatedAt(),
        isTableBill(purchase));
  }

  private static boolean isTableBill(Purchase purchase) {
    return purchase.getCafeTableGroupId() != null;
  }

  private void validateCreateRequest(CreateQuotationRequest request) {
    if (request == null) {
      throw new ValidationException("Quotation request cannot be null");
    }
    if (!StringUtils.hasText(request.getBusinessType())) {
      throw new ValidationException("Business type is required");
    }
  }

  private AddToCartRequest toAddToCartRequest(CreateQuotationRequest request) {
    AddToCartRequest cartRequest = new AddToCartRequest();
    cartRequest.setBusinessType(request.getBusinessType());
    cartRequest.setCustomerId(request.getCustomerId());
    cartRequest.setCustomerName(request.getCustomerName());
    cartRequest.setCustomerAddress(request.getCustomerAddress());
    cartRequest.setCustomerPhone(request.getCustomerPhone());
    cartRequest.setCustomerEmail(request.getCustomerEmail());
    cartRequest.setCustomerGstin(request.getCustomerGstin());
    cartRequest.setCustomerDlNo(request.getCustomerDlNo());
    cartRequest.setCustomerPan(request.getCustomerPan());
    cartRequest.setCustomerPartyType(request.getCustomerPartyType());
    cartRequest.setCustomerUserId(request.getCustomerUserId());
    cartRequest.setItems(List.of());
    return cartRequest;
  }

  /** A new bill's customer; {@code name} is null when nothing was typed. */
  public record BillCustomer(String id, String name) {}

  /** The customer for these details: the shop's own, a new one, or the General Customer. */
  public BillCustomer customerOf(String shopId, CreateQuotationRequest request) {
    return customerOf(shopId, toAddToCartRequest(request));
  }

  private BillCustomer customerOf(String shopId, AddToCartRequest request) {
    String id =
        customerService.resolvePurchaseCustomerId(
            shopId, request.getCustomerId(), PurchaseCustomerRequests.fromCart(request));
    return new BillCustomer(id, PurchaseCustomerRequests.displayNameOverlay(id, request));
  }

  private static int baseQuantityOrZero(PurchaseItem item) {
    if (item.getBaseQuantity() != null && item.getBaseQuantity() > 0) {
      return item.getBaseQuantity();
    }
    if (item.getQuantity() != null) {
      return item.getQuantity().intValue();
    }
    return 0;
  }
}
