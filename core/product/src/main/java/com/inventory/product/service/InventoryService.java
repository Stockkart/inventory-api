package com.inventory.product.service;

import com.inventory.ocr.api.port.OcrQuotaGuard;
import com.inventory.reminders.api.ReminderScheduling;
import com.inventory.reminders.api.InventoryReminderRequest;
import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.PurchaseTaxTreatment;
import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.heavy.HeavyRequestLimiter;
import com.inventory.common.util.GstStateCode;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.util.TxnIdGenerator;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.VendorPurchaseInvoice;
import com.inventory.product.domain.model.VendorPurchaseInvoiceLine;
import com.inventory.product.domain.repository.VendorPurchaseInvoiceRepository;
import com.inventory.product.utils.PurchaseTaxBasis;
import com.inventory.product.utils.PurchaseTaxBasisResolver;
import com.inventory.product.utils.SchemeUpdateUtils;
import com.inventory.product.utils.VendorInvoiceTotals;
import com.inventory.product.utils.constants.ProductMetricsConstants;
import com.inventory.pricing.api.PricingClearFields;
import com.inventory.user.domain.model.Vendor;
import com.inventory.user.domain.repository.VendorRepository;
import com.inventory.product.rest.dto.request.VendorPurchaseInvoiceRequest;
import com.inventory.ocr.api.InvoicePricingLayout;
import com.inventory.ocr.api.InvoiceParser;
import com.inventory.ocr.api.StockSheetParser;
import com.inventory.product.service.ocr.InvoicePricingLayoutResolver;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.enums.SchemeType;
import com.inventory.product.domain.model.UnitConversion;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.rest.dto.request.BulkCreateInventoryRequest;
import com.inventory.product.rest.dto.request.CreateInventoryItemRequest;
import com.inventory.product.rest.dto.request.CreateInventoryRequest;
import com.inventory.product.rest.dto.request.UpdateInventoryRequest;
import com.inventory.product.rest.dto.response.BulkCreateInventoryResponse;
import com.inventory.product.utils.CostPriceSanity;
import com.inventory.product.rest.dto.response.InventoryDetailResponse;
import com.inventory.product.rest.dto.response.InventoryExpiryBucketsResponse;
import com.inventory.product.rest.dto.response.InventoryListResponse;
import com.inventory.product.rest.dto.response.InventoryReceiptResponse;
import com.inventory.product.rest.dto.response.InventorySummaryDto;
import com.inventory.product.rest.dto.response.LotDetailDto;
import com.inventory.product.rest.dto.response.LotListResponse;
import com.inventory.product.rest.dto.response.LotSummaryDto;
import com.inventory.product.rest.dto.response.PageMeta;
import com.inventory.product.rest.dto.response.ParsedInventoryListResponse;
import com.inventory.pluginengine.VerticalFieldsReader;
import com.inventory.pluginengine.schema.InventoryVerticalRequestNormalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import com.inventory.product.mapper.InventoryMapper;
import com.inventory.product.mapper.ParsedInventoryMapper;
import com.inventory.product.utils.InventorySearchQueryParser;
import com.inventory.product.service.vertical.InventoryVerticalExpiryHandler;
import com.inventory.product.service.vertical.InventoryVerticalExtensionHandler;
import com.inventory.product.service.vertical.InventoryVerticalSearchHandler;
import com.inventory.product.service.vertical.InventoryVerticalValidationHandler;
import com.inventory.product.validation.ImageValidator;
import com.inventory.product.validation.InventoryValidator;
import com.inventory.product.validation.StockSheetValidator;
import lombok.extern.slf4j.Slf4j;
import org.bson.types.ObjectId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@Transactional
public class InventoryService {

  @Autowired(required = false)
  private com.inventory.common.tx.MongoTx mongoTx;

  @Autowired
  private HeavyRequestLimiter heavyRequestLimiter;

  @Autowired
  private InventoryRepository inventoryRepository;

  @Autowired
  private com.inventory.product.search.InventorySearchEngine searchEngine;

  /**
   * {@code pipeline} (default) runs the one-query advanced engine; {@code legacy} keeps the old
   * three-collection handler for one release as a safety switch (advanced-product-search R10.8).
   */
  @org.springframework.beans.factory.annotation.Value("${stockkart.search.engine:pipeline}")
  private String searchEngineMode;

  @Autowired
  private VendorPurchaseInvoiceRepository vendorPurchaseInvoiceRepository;

  @Autowired
  private VendorRepository vendorRepository;

  @Autowired
  private InventoryMapper inventoryMapper;

  @Autowired
  private ProductService productService;

  @Autowired
  private InventoryValidator inventoryValidator;

  @Autowired
  private com.inventory.product.validation.VendorPurchaseInvoiceValidator
      vendorPurchaseInvoiceValidator;

  @Autowired
  private PurchaseTaxRecorder purchaseTaxRecorder;

  @Autowired
  private DeliveryChargeRecorder deliveryChargeRecorder;

  @Autowired
  private PurchaseTaxTreatmentResolver purchaseTaxTreatmentResolver;

  @Autowired
  private ChargeGstChoices chargeGstChoices;

  @Autowired
  private PackagingUnitService packagingUnitService;

  @Autowired
  private ReminderScheduling reminderService;

  @Autowired
  private com.inventory.user.domain.repository.ShopVendorRepository shopVendorRepository;

  @Autowired
  private InvoiceParser invoiceParserService;

  @Autowired
  private OcrQuotaGuard ocrQuotaGuard;

  @Autowired
  private ParsedInventoryMapper parsedInventoryMapper;

  @Autowired
  private com.inventory.product.validation.ImageValidator imageValidator;

  @Autowired
  private StockSheetValidator stockSheetValidator;

  @Autowired
  private StockSheetParser excelStockParser;

  @Autowired(required = false)
  private com.inventory.metrics.MetricsWrapper metrics;

  @Autowired
  private com.inventory.credit.api.CreditLedger creditLedger;

  @Autowired
  private com.inventory.accounting.api.AccountingFacade accountingFacade;

  @Autowired
  private com.inventory.product.domain.repository.ShopRepository shopRepository;

  @Autowired
  private InventoryVerticalValidationHandler inventoryVerticalValidationHandler;

  @Autowired
  private InventoryVerticalExtensionHandler inventoryVerticalExtensionHandler;

  @Autowired
  private com.inventory.product.domain.model.catalog.InventoryProductReadHandler
      inventoryProductReadHandler;

  @Autowired
  private com.inventory.product.domain.model.pricing.InventoryPricingReadHandler
      inventoryPricingReadHandler;

  @Autowired
  private InventoryVerticalSearchHandler inventoryVerticalSearchHandler;

  @Autowired
  private InventoryVerticalExpiryHandler inventoryVerticalExpiryHandler;

  @Autowired
  private com.inventory.product.domain.repository.ProductRepository productRepository;

  @Autowired
  private QuotationService quotationService;

  /**
   * Parse invoice image and extract inventory items using OCR.
   * Validates the image file and converts parsed items to CreateInventoryItemRequest format.
   *
   * @param image the invoice image file to process
   * @return ParsedInventoryListResponse containing list of CreateInventoryItemRequest items
   * @throws ValidationException if image file is empty or invalid content type
   * @throws BaseException if there's an error reading the file or parsing the invoice
   */
  @Transactional(readOnly = true)
  public ParsedInventoryListResponse parseInvoiceImage(MultipartFile image) {
    return parseInvoiceImages(java.util.List.of(image), null);
  }

  /**
   * Parse one or more invoice images (e.g. multi-page purchase bill) and merge line items in order.
   */
  @Transactional(readOnly = true)
  public ParsedInventoryListResponse parseInvoiceImages(java.util.List<MultipartFile> images) {
    return parseInvoiceImages(images, null);
  }

  /**
   * Parse one or more invoice images using the shop's price layout (retailer vs wholesaler).
   */
  @Transactional(readOnly = true)
  public ParsedInventoryListResponse parseInvoiceImages(
      java.util.List<MultipartFile> images, String shopId) {
    imageValidator.validateInvoiceImageBatch(images);
    java.util.List<byte[]> bytesList = new java.util.ArrayList<>();
    for (MultipartFile image : images) {
      try {
        bytesList.add(image.getBytes());
      } catch (IOException e) {
        log.error("Error reading image file {}: {}", image.getOriginalFilename(), e.getMessage(), e);
        throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR,
            "Error reading image file: " + e.getMessage(), e);
      }
    }
    return parseInvoiceImagesFromBytes(bytesList, shopId);
  }

  /**
   * Parse one or more invoice images from raw bytes (e.g. QR mobile upload batch).
   */
  @Transactional(readOnly = true)
  public ParsedInventoryListResponse parseInvoiceImagesFromBytes(java.util.List<byte[]> imageBytesList) {
    return parseInvoiceImagesFromBytes(imageBytesList, null);
  }

  /**
   * Parse one or more invoice images from raw bytes using the shop's price layout.
   */
  @Transactional(readOnly = true)
  public ParsedInventoryListResponse parseInvoiceImagesFromBytes(
      java.util.List<byte[]> imageBytesList, String shopId) {
    if (imageBytesList == null || imageBytesList.isEmpty()) {
      throw new ValidationException("At least one image is required");
    }
    if (imageBytesList.size() > ImageValidator.MAX_INVOICE_IMAGES) {
      throw new ValidationException("At most " + ImageValidator.MAX_INVOICE_IMAGES + " images per request");
    }
    for (int i = 0; i < imageBytesList.size(); i++) {
      byte[] bytes = imageBytesList.get(i);
      imageValidator.validateImageBytes(bytes);
      imageValidator.validateInvoiceImageSize(i, bytes.length);
    }

    boolean metered = StringUtils.hasText(shopId);
    if (metered) {
      ocrQuotaGuard.requireUnit(shopId);
    }

    InvoicePricingLayout layout = resolveInvoicePricingLayout(shopId);
    log.info("Processing invoice parsing for {} image(s) shopId={} layout={}",
        imageBytesList.size(), shopId, layout);
    // at most a few uploads parse at once (images in memory; the OCR provider rate-limits); the
    // desktop upload waits briefly then gets "busy", the phone upload's background parse waits longer
    ParsedInventoryListResponse parsed;
    try (HeavyRequestLimiter.Permit ignored = heavyRequestLimiter.acquire(HeavyKind.OCR)) {
      parsed = parseImages(imageBytesList, layout);
    }
    if (metered) {
      ocrQuotaGuard.recordUnit(shopId);
    }
    return parsed;
  }

  private ParsedInventoryListResponse parseImages(
      java.util.List<byte[]> imageBytesList, InvoicePricingLayout layout) {
    java.util.List<CreateInventoryItemRequest> mergedItems = new java.util.ArrayList<>();
    com.inventory.product.rest.dto.response.ParsedVendorInvoiceDto vendorInvoice = null;

    for (int i = 0; i < imageBytesList.size(); i++) {
      log.info("Parsing invoice image {}/{}", i + 1, imageBytesList.size());
      ParsedInventoryListResponse page = parseInvoiceImageFromBytes(imageBytesList.get(i), layout);
      if (page.getItems() != null && !page.getItems().isEmpty()) {
        mergedItems.addAll(page.getItems());
      }
      if (vendorInvoice == null && page.getVendorPurchaseInvoice() != null) {
        vendorInvoice = page.getVendorPurchaseInvoice();
      }
    }

    log.info("Multi-image invoice parse done: {} image(s), {} total line item(s)",
        imageBytesList.size(), mergedItems.size());
    return parsedInventoryMapper.toParsedInventoryListResponse(mergedItems, vendorInvoice);
  }

  /**
   * Parse invoice image from raw bytes (e.g. when bytes are read synchronously before async processing).
   * Use this when processing in a background thread to avoid accessing MultipartFile temp files after request completes.
   *
   * @param imageBytes the invoice image bytes
   * @return ParsedInventoryListResponse containing list of CreateInventoryItemRequest items
   * @throws ValidationException if image bytes are empty
   * @throws BaseException if there's an error parsing the invoice
   */
  @Transactional(readOnly = true)
  public ParsedInventoryListResponse parseInvoiceImageFromBytes(byte[] imageBytes) {
    return parseInvoiceImageFromBytes(imageBytes, InvoicePricingLayout.WHOLESALER);
  }

  @Transactional(readOnly = true)
  public ParsedInventoryListResponse parseInvoiceImageFromBytes(
      byte[] imageBytes, InvoicePricingLayout layout) {
    imageValidator.validateImageBytes(imageBytes);
    InvoicePricingLayout resolved = InvoicePricingLayout.orDefault(layout);

    try {
      List<com.inventory.ocr.api.ParsedInvoiceItem> parsedItems =
          invoiceParserService.parseInvoiceImage(imageBytes, resolved);

      List<CreateInventoryItemRequest> items =
          parsedInventoryMapper.toCreateInventoryItemRequestList(parsedItems);

      log.info("Invoice parsing completed successfully. Extracted {} inventory items layout={}",
          items.size(), resolved);
      return parsedInventoryMapper.toParsedInventoryListResponse(items);
    } catch (Exception e) {
      log.error("Error parsing invoice image: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR,
          "Error parsing invoice: " + e.getMessage(), e);
    }
  }

  private InvoicePricingLayout resolveInvoicePricingLayout(String shopId) {
    if (!StringUtils.hasText(shopId)) {
      return InvoicePricingLayout.WHOLESALER;
    }
    return shopRepository.findById(shopId)
        .map(InvoicePricingLayoutResolver::fromShop)
        .orElse(InvoicePricingLayout.WHOLESALER);
  }

  /**
   * Parse Excel stock sheet and extract inventory items for migration.
   * Supports .xls and .xlsx from various legacy apps with auto-detected column mapping.
   *
   * @param file the Excel file to parse
   * @return ParsedInventoryListResponse containing list of CreateInventoryItemRequest items
   */
  @Transactional(readOnly = true)
  public ParsedInventoryListResponse parseStockSheet(MultipartFile file) {
    log.info("Processing stock sheet parse request for file: {}, size: {} bytes",
        file.getOriginalFilename(), file.getSize());

    stockSheetValidator.validateStockSheet(file);

    try {
      List<com.inventory.ocr.api.ParsedInvoiceItem> parsedItems =
          excelStockParser.parse(file.getInputStream(), file.getOriginalFilename());

      List<CreateInventoryItemRequest> items =
          parsedInventoryMapper.toCreateInventoryItemRequestList(parsedItems);

      log.info("Stock sheet parsing completed. Extracted {} inventory items", items.size());
      return parsedInventoryMapper.toParsedInventoryListResponse(items);
    } catch (IOException e) {
      log.error("Error reading Excel file: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR,
          "Error reading Excel file: " + e.getMessage(), e);
    } catch (Exception e) {
      log.error("Error parsing stock sheet: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR,
          "Error parsing stock sheet: " + e.getMessage(), e);
    }
  }

  /**
   * Bulk create inventory items with shared vendorId and lotId.
   * 
   * @param bulkRequest the bulk creation request
   * @param userId the user ID
   * @param shopId the shop ID
   * @return bulk creation response with created items
   */
  public BulkCreateInventoryResponse bulkCreate(BulkCreateInventoryRequest bulkRequest, String userId, String shopId) {
    // one MongoDB transaction: the invoice, every lot (product, pricing, stock), the vendor due and
    // the purchase journal together or not at all (a half-registered bill left lots without a journal)
    if (mongoTx != null) {
      return mongoTx.run(com.inventory.common.tx.MongoTx.VENDOR_INVOICE, shopId,
          () -> registerPurchase(bulkRequest, userId, shopId));
    }
    return registerPurchase(bulkRequest, userId, shopId);
  }

  private BulkCreateInventoryResponse registerPurchase(
      BulkCreateInventoryRequest bulkRequest, String userId, String shopId) {
    List<InventoryReceiptResponse> createdItems = new ArrayList<>();

    List<CreateInventoryItemRequest> itemRequests = bulkRequest.getItems();
    if (itemRequests == null || itemRequests.isEmpty()) {
      throw new ValidationException("At least one product is required for bulk registration");
    }

    boolean allBasic =
        itemRequests.stream().allMatch(item -> item.getBillingMode() == BillingMode.BASIC);

    boolean hasVendor = StringUtils.hasText(bulkRequest.getVendorId());
    if (hasVendor) {
      validateVendorId(bulkRequest.getVendorId(), shopId);
    } else if (!allBasic) {
      // Estimate lock may omit vendor; only BASIC (estimate-only) lots are allowed without one.
      throw new ValidationException("Vendor is required for bulk inventory registration");
    }

    List<String> validationErrors = new ArrayList<>();
    for (int i = 0; i < itemRequests.size(); i++) {
      CreateInventoryItemRequest itemRequest = itemRequests.get(i);
      try {
        CreateInventoryRequest fullRequest =
            inventoryMapper.toCreateInventoryRequest(
                itemRequest, bulkRequest.getVendorId(), null);
        validateCreateInventoryRequest(fullRequest, shopId);
      } catch (ValidationException e) {
        String itemLabel =
            StringUtils.hasText(itemRequest.getName())
                ? itemRequest.getName()
                : "item-" + (i + 1);
        validationErrors.add(itemLabel + ": " + describeValidationFailure(e));
      } catch (Exception e) {
        String itemLabel =
            StringUtils.hasText(itemRequest.getName())
                ? itemRequest.getName()
                : "item-" + (i + 1);
        String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        validationErrors.add(itemLabel + ": " + message);
      }
    }
    if (!validationErrors.isEmpty()) {
      throw new ValidationException(new LinkedHashSet<>(validationErrors));
    }

    VendorPurchaseInvoiceRequest invReq = bulkRequest.getVendorPurchaseInvoice();
    boolean userInvoice =
        invReq != null && StringUtils.hasText(invReq.getInvoiceNo());

    VendorPurchaseInvoice pendingInvoice = new VendorPurchaseInvoice();
    pendingInvoice.setShopId(shopId);
    pendingInvoice.setVendorId(bulkRequest.getVendorId());
    pendingInvoice.setTxnId(TxnIdGenerator.newId());
    pendingInvoice.setCreatedAt(Instant.now());
    pendingInvoice.setCreatedByUserId(userId);
    pendingInvoice.setLines(new ArrayList<>());

    if (userInvoice) {
      String normalizedNo = invReq.getInvoiceNo().trim();
      if (hasVendor
          && vendorPurchaseInvoiceRepository.existsByShopIdAndVendorIdAndInvoiceNo(
              shopId, bulkRequest.getVendorId(), normalizedNo)) {
        throw new ValidationException(
            "An invoice with this number already exists for this vendor");
      }
      pendingInvoice.setInvoiceNo(normalizedNo);
      pendingInvoice.setSynthetic(Boolean.FALSE);
    } else {
      pendingInvoice.setInvoiceNo("AUTO-" + new ObjectId().toHexString());
      pendingInvoice.setSynthetic(Boolean.TRUE);
    }
    if (invReq != null) {
      vendorPurchaseInvoiceValidator.validateHeader(invReq);
      pendingInvoice.setInvoiceDate(invReq.getInvoiceDate());
      pendingInvoice.setLineSubTotal(invReq.getLineSubTotal());
      pendingInvoice.setTaxTotal(invReq.getTaxTotal());
      pendingInvoice.setShippingCharge(invReq.getShippingCharge());
      pendingInvoice.setOtherCharges(invReq.getOtherCharges());
      pendingInvoice.setOverallDiscount(invReq.getOverallDiscount());
      pendingInvoice.setRoundOff(invReq.getRoundOff());
      pendingInvoice.setInvoiceTotal(invReq.getInvoiceTotal());
      pendingInvoice.setPaymentMethod(invReq.getPaymentMethod());
      pendingInvoice.setPaidAmount(invReq.getPaidAmount());
      pendingInvoice.setOffInvoiceChargesPaidBy(invReq.getOffInvoiceChargesPaidBy());
      // The bill decides; else its lines (cost at MRP means GST is inside it, cost below MRP
      // means it is added on top); else the vendor's usual convention. A choice the lines
      // contradict is refused until the operator confirms it from the paper.
      PurchaseTaxTreatmentResolver.Resolved treatment = purchaseTaxTreatmentResolver.resolve(
          invReq.getTaxTreatment(), bulkRequest.getVendorId(), itemRequests);
      if (treatment.conflict() && !Boolean.TRUE.equals(invReq.getConfirmTaxTreatment())) {
        throw new ValidationException(treatment.conflictMessage());
      }
      pendingInvoice.setTaxTreatment(treatment.treatment());
      // As the preview decided them: the bill's choice, else this vendor's usual, else none.
      ChargeGstChoices.Resolved chargeGst = chargeGstChoices.resolve(
          invReq.getShippingGst(), invReq.getOtherChargesGst(), bulkRequest.getVendorId());
      pendingInvoice.setShippingGst(chargeGst.shipping());
      pendingInvoice.setOtherChargesGst(chargeGst.other());
    }

    try {
      pendingInvoice = vendorPurchaseInvoiceRepository.save(pendingInvoice);
    } catch (DuplicateKeyException e) {
      throw new ValidationException(
          "An invoice with this number already exists for this vendor");
    }

    String registrationId = pendingInvoice.getId();

    log.info(
        "Bulk creating {} inventory items with vendorPurchaseInvoiceId: {} and vendorId: {}",
        itemRequests.size(),
        registrationId,
        bulkRequest.getVendorId());

    List<VendorPurchaseInvoiceLine> invoiceLines = new ArrayList<>();
    List<String> itemWarnings = new ArrayList<>();
    for (CreateInventoryItemRequest itemRequest : itemRequests) {
      CostPriceSanity.check(
              itemRequest.getName(),
              itemRequest.getCostPrice(),
              itemRequest.getSellingPrice() != null
                  ? itemRequest.getSellingPrice()
                  : itemRequest.getPriceToRetail())
          .ifPresent(itemWarnings::add);
      CreateInventoryRequest fullRequest =
          inventoryMapper.toCreateInventoryRequest(
              itemRequest, bulkRequest.getVendorId(), registrationId);
      fullRequest.setVendorPurchaseInvoiceId(registrationId);
      fullRequest.setCostPriceIncludesTax(
          pendingInvoice.getTaxTreatment() == PurchaseTaxTreatment.INCLUSIVE);
      InventoryVerticalRequestNormalizer.normalizeCreate(fullRequest);

      InventoryReceiptResponse response = create(fullRequest, userId, shopId);
      createdItems.add(response);

      VendorPurchaseInvoiceLine line = inventoryMapper.toInvoiceLine(itemRequest);
      line.setLineIndex(invoiceLines.size());
      line.setInventoryId(response.getId());
      invoiceLines.add(line);
    }

    pendingInvoice.setLines(invoiceLines);
    purchaseTaxRecorder.record(pendingInvoice);
    deliveryChargeRecorder.record(pendingInvoice);
    rememberVendorTaxTreatment(bulkRequest.getVendorId(), invReq);
    rememberVendorChargeGst(bulkRequest.getVendorId(), invReq);
    vendorPurchaseInvoiceRepository.save(pendingInvoice);
    if (metrics != null) {
      com.inventory.common.tx.MongoTx.afterCommit(() -> metrics.record(
          ProductMetricsConstants.VENDOR_PURCHASES,
          1,
          "module",
          ProductMetricsConstants.MODULE));
    }
    String returnedInvoiceId = pendingInvoice.getId();

    log.info("Bulk creation completed: {} created", createdItems.size());

    String creditEntryId = null;
    // BASIC (estimate-only) stock-in never posts credit or accounting — REGULAR bulk create does.
    if (!allBasic) {
      var invOpt = vendorPurchaseInvoiceRepository.findById(returnedInvoiceId);
      if (invOpt.isPresent()) {
        VendorPurchaseInvoice persistedInvoice = invOpt.get();
        creditEntryId = postCreditAndAccountingForVendorInvoice(persistedInvoice, shopId, userId);
      }
    }

    if (metrics != null && !createdItems.isEmpty()) {
      int added = createdItems.size();
      com.inventory.common.tx.MongoTx.afterCommit(() -> {
        metrics.record(
            ProductMetricsConstants.INVENTORY_OPERATION,
            1,
            "module",
            ProductMetricsConstants.MODULE,
            "operation",
            "bulk_create");
        metrics.record(
            ProductMetricsConstants.INVENTORY_ITEMS_ADDED,
            added,
            "module",
            ProductMetricsConstants.MODULE);
      });
    }

    BulkCreateInventoryResponse out =
        inventoryMapper.toBulkCreateInventoryResponse(
            createdItems, 0, returnedInvoiceId);
    out.setItemErrors(null);
    out.setItemWarnings(itemWarnings.isEmpty() ? null : itemWarnings);
    out.setCreditEntryId(creditEntryId);
    return out;
  }

  private void validateCreateInventoryRequest(CreateInventoryRequest request, String shopId) {
    InventoryVerticalRequestNormalizer.normalizeCreate(request);
    inventoryValidator.validateCreateRequest(request);
    inventoryVerticalValidationHandler.validateCreate(shopId, request);
  }

  private static String describeValidationFailure(ValidationException exception) {
    if (exception.getValidationErrors() != null && !exception.getValidationErrors().isEmpty()) {
      return String.join("; ", exception.getValidationErrors());
    }
    return exception.getMessage() != null ? exception.getMessage() : "Validation failed";
  }

  private String postCreditChargeForVendorInvoice(
      VendorPurchaseInvoice inv, String shopId, String userId) {
    if (creditLedger == null || inv == null) {
      return null;
    }
    BigDecimal total = deriveInvoiceTotalForCredit(inv);
    if (total.signum() <= 0) {
      return null;
    }
    String method = normalizePaymentMethod(inv.getPaymentMethod());
    BigDecimal paidNow = resolveVendorPaidNow(total, method, inv.getPaidAmount());
    if (paidNow.compareTo(total) > 0) {
      throw new ValidationException("Paid amount cannot exceed vendor invoice total");
    }
    BigDecimal outstanding = total.subtract(paidNow).setScale(4, RoundingMode.HALF_UP);
    if (outstanding.signum() <= 0) {
      return null;
    }

    String vendorId = StringUtils.hasText(inv.getVendorId()) ? inv.getVendorId().trim() : null;
    if (!StringUtils.hasText(vendorId)) {
      // Estimate-only stock-in may have no vendor; skip payable tracking until a vendor is set.
      return null;
    }
    String vendorName =
        vendorRepository
            .findById(vendorId)
            .map(Vendor::getName)
            .filter(StringUtils::hasText)
            .map(String::trim)
            .orElse("Vendor " + vendorId);

    com.inventory.credit.api.CreditCharge charge =
        com.inventory.credit.api.CreditCharge.builder()
            .partyType(com.inventory.credit.api.CreditPartyType.VENDOR)
            .partyId(vendorId)
            .partyDisplayName(vendorName)
            .amount(outstanding)
            .referenceType("PURCHASE")
            .referenceId(inv.getId())
            .sourceKey("PURCHASE:CREDIT:" + inv.getId())
            .note(
                "Vendor payable"
                    + (StringUtils.hasText(inv.getInvoiceNo())
                        ? " · Inv " + inv.getInvoiceNo().trim()
                        : ""))
            .build();
    return creditLedger.recordCharge(shopId, userId, charge);
  }

  /**
   * Vendor invoice credit charge and accounting journal in one transaction; failures roll back both.
   */
  private String postCreditAndAccountingForVendorInvoice(
      VendorPurchaseInvoice inv, String shopId, String userId) {
    String creditEntryId = postCreditChargeForVendorInvoice(inv, shopId, userId);
    postAccountingForVendorInvoice(inv, shopId, userId);
    return creditEntryId;
  }

  /**
   * Posts the canonical vendor purchase invoice double-entry into the accounting ledger via the
   * AccountingFacade. Idempotent on {@code sourceId == inv.getId()}; safe to re-run.
   */
  private void postAccountingForVendorInvoice(
      VendorPurchaseInvoice inv, String shopId, String userId) {
    if (accountingFacade == null || inv == null) {
      return;
    }
    String vendorId = StringUtils.hasText(inv.getVendorId()) ? inv.getVendorId().trim() : null;
    if (!StringUtils.hasText(vendorId)) {
      // BASIC estimate lock may omit vendor; skip ledger posting until a vendor is attached.
      return;
    }
    BigDecimal goodsValue =
        nz(inv.getLineSubTotal()).subtract(nz(inv.getOverallDiscount())).max(BigDecimal.ZERO);
    BigDecimal taxTotal = nz(inv.getTaxTotal());
    BigDecimal invoiceTotal = deriveInvoiceTotalForCredit(inv);
    if (invoiceTotal.signum() <= 0) {
      return;
    }
    BigDecimal paidNow =
        resolveVendorPaidNow(
            invoiceTotal, normalizePaymentMethod(inv.getPaymentMethod()), inv.getPaidAmount());
    String vendorName =
        vendorRepository
            .findById(vendorId)
            .map(Vendor::getName)
            .filter(StringUtils::hasText)
            .map(String::trim)
            .orElse("Vendor " + vendorId);

    java.time.LocalDate txnDate =
        inv.getInvoiceDate() != null
            ? java.time.LocalDate.ofInstant(inv.getInvoiceDate(), java.time.ZoneOffset.UTC)
            : (inv.getCreatedAt() != null
                ? java.time.LocalDate.ofInstant(inv.getCreatedAt(), java.time.ZoneOffset.UTC)
                : java.time.LocalDate.now());

    // GST routing: split the combined taxTotal into CGST + SGST. Source of truth is per-line:
    // each {@link VendorPurchaseInvoiceLine} points to an inventory item whose {@code pricing}
    // doc carries the actual cgst / sgst rates. We compute CGST and SGST amounts per line and
    // sum them, falling back to shop-level rates only when an inventory or pricing lookup is
    // missing.
    //
    // A supplier in another state charges IGST instead, and the whole tax goes to that one head.
    // The books have to agree with the return: GSTR-2 places this purchase by the supplier's own
    // GSTIN, and posting it to the local heads would leave the ledger claiming credit under two
    // heads the return does not.
    boolean interstate = purchaseTaxRecorder.isInterstate(inv);
    GstSplit gst =
        interstate ? new GstSplit(BigDecimal.ZERO, BigDecimal.ZERO)
            : splitTaxByLines(shopId, inv, taxTotal);
    BigDecimal inputIgst = interstate ? taxTotal : BigDecimal.ZERO;
    String paymentMethod = normalizePaymentMethod(inv.getPaymentMethod());
    com.inventory.accounting.api.VendorPurchaseInvoicePostingRequest req =
        com.inventory.accounting.api.VendorPurchaseInvoicePostingRequest.builder()
            .sourceId(ledgerSourceId(inv))
            .invoiceNo(inv.getInvoiceNo())
            .txnDate(txnDate)
            .vendorId(vendorId)
            .vendorDisplayName(vendorName)
            .goodsValue(goodsValue)
            .inputCgst(gst.cgst())
            .inputSgst(gst.sgst())
            .inputIgst(inputIgst)
            // On the invoice: owed to the vendor with the goods. Recorded only: paid by the shop
            // itself, outside the bill, so it is an expense against cash or bank instead.
            .shippingCharge(ChargeGst.onInvoiceAmount(inv.getShippingCharge(), inv.getShippingGst()))
            .otherCharges(ChargeGst.onInvoiceAmount(inv.getOtherCharges(), inv.getOtherChargesGst()))
            .offInvoiceShipping(ChargeGst.offInvoiceAmount(inv.getShippingCharge(), inv.getShippingGst()))
            .offInvoiceOtherCharges(
                ChargeGst.offInvoiceAmount(inv.getOtherCharges(), inv.getOtherChargesGst()))
            .offInvoicePaidBy(inv.getOffInvoiceChargesPaidBy())
            .roundOff(nz(inv.getRoundOff()))
            .invoiceTotal(invoiceTotal)
            .paidAmount(paidNow)
            .paymentMethod(paymentMethod)
            .build();
    accountingFacade.postVendorPurchaseInvoice(shopId, userId, req);
  }

  /**
   * Brings the ledger in line with an amended invoice header.
   *
   * <p>The live entry is reversed, so the original figures stay on record, and the invoice is
   * posted again with its corrected header under a new source id. An invoice that was never
   * posted (no vendor, nothing owed) is left alone, as stock-in left it.
   */
  public void repostAccountingAfterAmend(
      VendorPurchaseInvoice inv, String shopId, String userId, String reason) {
    if (accountingFacade == null || inv == null || !StringUtils.hasText(inv.getVendorId())) {
      return;
    }
    java.util.Optional<com.inventory.accounting.api.JournalEntryView> live =
        accountingFacade.findBySource(
            shopId,
            com.inventory.accounting.api.JournalSource.VENDOR_PURCHASE_INVOICE,
            ledgerSourceId(inv));
    if (live.isEmpty()) {
      return;
    }
    if (live.get().status() != com.inventory.accounting.api.JournalStatus.REVERSED) {
      accountingFacade.reverse(shopId, userId, live.get().id(), "Invoice amended: " + reason);
    }
    inv.setLedgerSourceId(inv.getId() + ":amend:" + Instant.now().toEpochMilli());
    postAccountingForVendorInvoice(inv, shopId, userId);
  }

  private static String ledgerSourceId(VendorPurchaseInvoice inv) {
    return StringUtils.hasText(inv.getLedgerSourceId()) ? inv.getLedgerSourceId() : inv.getId();
  }

  /**
   * Splits a combined {@code taxTotal} into CGST + SGST for the journal.
   *
   * <p>The split comes from {@link PurchaseTaxBasisResolver} — the same per-line basis GSTR-2
   * reports from — so the ledger and the return read one answer. The stated {@code taxTotal} is
   * the amount (it is what the vendor is owed, so the entry has to balance on it) and the basis
   * gives the ratio. Lines with no rate contribute nothing; if none has a rate, the tax is split
   * evenly (intra-state CGST and SGST are always equal halves).
   */
  private GstSplit splitTaxByLines(String shopId, VendorPurchaseInvoice inv, BigDecimal taxTotal) {
    BigDecimal total = nz(taxTotal);
    BigDecimal zero = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    if (total.signum() <= 0) {
      return new GstSplit(zero, zero);
    }

    // IGST is not posted yet: the ledger has no place of supply for a purchase, so the basis is
    // read as intra-state.
    PurchaseTaxBasis basis =
        PurchaseTaxBasisResolver.resolve(
            inv, purchaseTaxRecorder.pricingByInventoryId(inv.getLines())::get,
            inv.getTaxTreatment(), false);
    java.util.Optional<PurchaseTaxBasis.IntraStateSplit> split = basis.splitStated(total);
    if (split.isPresent()) {
      return new GstSplit(split.get().centralTax(), split.get().stateTax());
    }

    // No line carries a rate: intra-state GST is always half CGST, half SGST.
    return splitByRatio(total, BigDecimal.ZERO, BigDecimal.ZERO);
  }

  /** The pricing record behind a purchase line's lot, or null when either is missing. */

  /** Ratio split; with no rates (both zero) an even split. */
  private static GstSplit splitByRatio(
      BigDecimal total, BigDecimal cgstPct, BigDecimal sgstPct) {
    BigDecimal zero = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    if (cgstPct.signum() > 0 && sgstPct.signum() > 0) {
      BigDecimal denom = cgstPct.add(sgstPct);
      BigDecimal cgst = total.multiply(cgstPct).divide(denom, 4, RoundingMode.HALF_UP);
      BigDecimal sgst = total.subtract(cgst).setScale(4, RoundingMode.HALF_UP);
      return new GstSplit(cgst, sgst);
    }
    if (cgstPct.signum() > 0) return new GstSplit(total.setScale(4, RoundingMode.HALF_UP), zero);
    if (sgstPct.signum() > 0) return new GstSplit(zero, total.setScale(4, RoundingMode.HALF_UP));
    BigDecimal half = total.divide(BigDecimal.valueOf(2), 4, RoundingMode.HALF_UP);
    return new GstSplit(
        total.subtract(half).setScale(4, RoundingMode.HALF_UP),
        half.setScale(4, RoundingMode.HALF_UP));
  }

  /**
   * Remembers how a supplier bills, from the bill in front of the operator.
   *
   * <p>The question can only be answered with an invoice in hand -- whether the printed line
   * amount already contains the tax is a fact about the paper, not something anyone knows while
   * typing a supplier's phone number into a form. So it is asked where it is answerable, at stock
   * in, and kept for next time.
   *
   * <p>The latest answer wins. A supplier that changes how it bills is telling us so through its
   * bills, and an operator correcting the choice on today's invoice means the stored one was
   * wrong; either way the newer answer came from someone looking at a real document. Only an
   * explicit choice is recorded -- leaving the field on "as this vendor usually bills" says
   * nothing new and overwrites nothing.
   *
   * <p>Never fatal. The stock is registered and the invoice is right regardless; failing to
   * remember only means being asked again next time.
   */
  private void rememberVendorTaxTreatment(String vendorId, VendorPurchaseInvoiceRequest invReq) {
    if (invReq == null || invReq.getTaxTreatment() == null || !StringUtils.hasText(vendorId)) {
      return;
    }
    try {
      vendorRepository.findById(vendorId.trim()).ifPresent(vendor -> {
        PurchaseTaxTreatment stated = invReq.getTaxTreatment();
        if (stated == vendor.getDefaultTaxTreatment()) {
          return;
        }
        PurchaseTaxTreatment previous = vendor.getDefaultTaxTreatment();
        vendor.setDefaultTaxTreatment(stated);
        vendor.setUpdatedAt(Instant.now());
        vendorRepository.save(vendor);
        log.info("Vendor {} now bills {} (was {}), learnt from invoice {}",
            vendor.getName(), stated, previous == null ? "unrecorded" : previous,
            invReq.getInvoiceNo());
      });
    } catch (RuntimeException e) {
      log.warn("Could not record how vendor {} bills; it will be asked again next time",
          vendorId, e);
    }
  }

  /**
   * Keeps how this bill's charges were taxed on the vendor for next time, the latest winning, as
   * {@link #rememberVendorTaxTreatment} does. Only an explicit choice, and only for a charge on the
   * bill: a bill without shipping says nothing about how this vendor taxes it. Never fatal.
   */
  void rememberVendorChargeGst(String vendorId, VendorPurchaseInvoiceRequest invReq) {
    if (invReq == null || !StringUtils.hasText(vendorId)) {
      return;
    }
    com.inventory.common.constants.ChargeGst shipping = positive(invReq.getShippingCharge())
        ? invReq.getShippingGst() : null;
    com.inventory.common.constants.ChargeGst other = positive(invReq.getOtherCharges())
        ? invReq.getOtherChargesGst() : null;
    if (shipping == null && other == null) {
      return;
    }
    try {
      vendorRepository.findById(vendorId.trim()).ifPresent(vendor -> {
        boolean changed = false;
        if (shipping != null && !shipping.equals(vendor.getDefaultShippingGst())) {
          vendor.setDefaultShippingGst(shipping);
          changed = true;
        }
        if (other != null && !other.equals(vendor.getDefaultOtherChargesGst())) {
          vendor.setDefaultOtherChargesGst(other);
          changed = true;
        }
        if (changed) {
          vendor.setUpdatedAt(Instant.now());
          vendorRepository.save(vendor);
        }
      });
    } catch (RuntimeException e) {
      log.warn("Could not remember how vendor {} charges GST on charges", vendorId, e);
    }
  }

  private static boolean positive(BigDecimal value) {
    return value != null && value.signum() > 0;
  }

  /** Per-invoice CGST / SGST slice; zero on an interstate purchase, where the whole tax is IGST. */
  private record GstSplit(BigDecimal cgst, BigDecimal sgst) {}

  private static BigDecimal deriveInvoiceTotalForCredit(VendorPurchaseInvoice inv) {
    return VendorInvoiceTotals.invoiceTotal(
        inv.getInvoiceTotal(), inv.getLineSubTotal(), inv.getTaxTotal(),
        ChargeGst.onInvoiceAmount(inv.getShippingCharge(), inv.getShippingGst()),
        ChargeGst.onInvoiceAmount(inv.getOtherCharges(), inv.getOtherChargesGst()),
        inv.getRoundOff(), inv.getOverallDiscount());
  }

  /**
   * Vendor purchase invoices default to {@code CREDIT} (i.e., owed to the vendor) when no
   * payment method is supplied. Historically this defaulted to {@code CASH}, which silently
   * routed the full invoice to Cash on Hand and drove the account negative for shops that had
   * not been seeded with opening cash. Treating credit as the default is both more accurate to
   * how B2B purchases work and forces an explicit user choice to claim a cash payment.
   */
  private static final java.util.Set<String> CASH_EQUIVALENT_METHODS =
      java.util.Set.of("CASH", "UPI", "BANK", "CARD");

  private static String normalizePaymentMethod(String raw) {
    if (!StringUtils.hasText(raw)) {
      return "CREDIT";
    }
    return raw.trim().toUpperCase();
  }

  private static BigDecimal resolveVendorPaidNow(
      BigDecimal total, String paymentMethod, BigDecimal paidAmount) {
    if (paidAmount != null && paidAmount.signum() >= 0) {
      BigDecimal capped = paidAmount.setScale(4, RoundingMode.HALF_UP);
      return capped.compareTo(total) > 0 ? total : capped;
    }
    if (CASH_EQUIVALENT_METHODS.contains(paymentMethod)) {
      return total;
    }
    return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
  }

  private static BigDecimal nz(BigDecimal v) {
    return v != null ? v : BigDecimal.ZERO;
  }

  public InventoryReceiptResponse create(CreateInventoryRequest request, String userId, String shopId) {
    try {
      InventoryVerticalRequestNormalizer.normalizeCreate(request);
      inventoryValidator.validateCreateRequest(request);
      inventoryVerticalValidationHandler.validateCreate(shopId, request);
      log.debug("Creating inventory for barcode: {} in shop: {}", request.getBarcode(), shopId);
      if (StringUtils.hasText(request.getVendorId())) {
        validateVendorId(request.getVendorId(), shopId);
      }
      String lotId = determineLotId(request.getLotId(), shopId);

      Inventory inventory = inventoryMapper.toEntity(request);
      inventory.setLotId(lotId);
      inventory.setShopId(shopId);
      inventory.setUserId(userId);
      inventory.setVendorId(request.getVendorId());
      String normalizedBaseUnit = normalizeUnitName(request.getBaseUnit());
      inventory.setBaseUnit(normalizedBaseUnit);
      inventory.setUnitConversions(resolveUnitConversionForCreate(
          request, normalizedBaseUnit));
      inventory.setPurchaseDate(request.getPurchaseDate() != null ? request.getPurchaseDate() : Instant.now());
      BillingMode billingMode = normalizeBillingMode(request.getBillingMode());
      inventory.setBillingMode(billingMode);
      if (billingMode == BillingMode.BASIC) {
        inventory.setSellRestriction(
            com.inventory.product.domain.model.enums.InventorySellRestriction.ESTIMATE_ONLY);
      } else if (inventory.getSellRestriction() == null) {
        inventory.setSellRestriction(
            com.inventory.product.domain.model.enums.InventorySellRestriction.ANY);
      }

      // Resolve catalog identity: reuse selected product, fork on identity edit, else match/create.
      inventory.setProductId(
          productService.resolveForRegistration(request.getProductId(), inventory, shopId));
      // Reads hydrate packaging from the product, so base counts must use the product's factor.
      adoptProductPackaging(inventory, shopId);

      int billQty = request.getCount() != null ? request.getCount() : 0;
      boolean useNewFixedUnits = request.getSchemePayFor() != null || request.getSchemeFree() != null;
      int schemeFreeUnits;
      if (request.getSchemeType() == SchemeType.PERCENTAGE
          && request.getSchemePercentage() != null && request.getSchemePercentage().signum() > 0) {
        BigDecimal pct = request.getSchemePercentage();
        schemeFreeUnits = pct.multiply(BigDecimal.valueOf(billQty))
            .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).intValue();
      } else if (useNewFixedUnits) {
        // New: quantity = count only; scheme is payFor + free (e.g. 10 + 2), not added to stock
        schemeFreeUnits = 0;
      } else {
        // Legacy: scheme = free units, total = count + scheme
        schemeFreeUnits = request.getScheme() != null ? request.getScheme() : 0;
      }
      int totalReceivedDisplay = billQty + schemeFreeUnits;
      int totalReceivedBase = toBaseQuantityFromDisplay(totalReceivedDisplay, inventory);
      BigDecimal displayTotalReceived = BigDecimal.valueOf(totalReceivedDisplay).setScale(4, RoundingMode.HALF_UP);
      inventory.setReceivedCount(displayTotalReceived);
      inventory.setCurrentCount(displayTotalReceived);
      inventory.setSoldCount(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
      inventory.setReceivedBaseCount(totalReceivedBase);
      inventory.setCurrentBaseCount(totalReceivedBase);
      inventory.setSoldBaseCount(0);
      if (useNewFixedUnits) {
        inventory.setSchemePayFor(request.getSchemePayFor() != null ? request.getSchemePayFor() : 0);
        inventory.setSchemeFree(request.getSchemeFree() != null ? request.getSchemeFree() : 0);
        inventory.setScheme(null);
      } else if (request.getScheme() != null) {
        inventory.setScheme(request.getScheme());
      }

      inventoryVerticalExtensionHandler.clearExtensionFieldsFromCore(shopId, inventory);

      inventory = inventoryRepository.save(inventory);

      inventoryVerticalExtensionHandler.persistAfterCreate(shopId, inventory, request);

      log.info("Successfully created inventory lot: {} for product: {} in shop: {}",
          inventory.getLotId(), inventory.getBarcode(), shopId);

      if (metrics != null) {
        int itemCount = request.getCount() != null ? request.getCount() : 1;
        int added = itemCount;
        com.inventory.common.tx.MongoTx.afterCommit(() -> {
          metrics.record(ProductMetricsConstants.INVENTORY_OPERATION, 1, "module", ProductMetricsConstants.MODULE, "operation", "create");
          metrics.record(ProductMetricsConstants.INVENTORY_ITEMS_ADDED, added, "module", ProductMetricsConstants.MODULE);
        });
      }

      InventoryReminderRequest reminderRequest = inventoryMapper.toInventoryReminderRequest(
          request, shopId, inventory.getId(), VerticalFieldsReader.expiryDateFrom(request));
      reminderService.createReminderForInventoryCreate(reminderRequest);
      boolean reminderCreated =
          reminderRequest.expiryDate() != null
              || (reminderRequest.customReminders() != null
                  && !reminderRequest.customReminders().isEmpty());
      return inventoryMapper.toReceiptResponseWithReminder(inventory, reminderCreated);

    } catch (ValidationException e) {
      log.warn("Validation error in create inventory: {}", e.getMessage());
      throw e;
    } catch (BaseException e) {
      log.warn("Business error in create inventory: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while creating inventory: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error processing inventory");
    } catch (Exception e) {
      log.error("Unexpected error while creating inventory: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Failed to process inventory");
    }
  }

  public InventoryListResponse list(String shopId, int page, int size) {
    return list(shopId, page, size, true);
  }

  /**
   * @param includeZeroStock when false, sold-out lots are left out of the page and of the total.
   */
  public InventoryListResponse list(String shopId, int page, int size, boolean includeZeroStock) {
    try {
      inventoryValidator.validateShopId(shopId);

      log.debug("Listing inventory for shop: {}", shopId);
      int effectiveSize = size > 0 ? size : 10;

      InventoryVerticalSearchHandler.VerticalSearchPage searchPage =
          inventoryVerticalSearchHandler.listPage(
              shopId, null, effectiveSize, page * effectiveSize, includeZeroStock);

      List<InventorySummaryDto> summaries =
          toSummariesWithExtensions(shopId, searchPage.items());

      long totalItems =
          includeZeroStock
              ? inventoryRepository.countByShopId(shopId)
              : inventoryRepository.countByShopIdAndCurrentCountGreaterThan(
                  shopId, BigDecimal.ZERO);
      int totalPages = (int) Math.ceil((double) totalItems / effectiveSize);

      PageMeta pageMeta = new PageMeta(page, effectiveSize, totalItems, totalPages);

      return inventoryMapper.toInventoryListResponse(summaries, pageMeta);

    } catch (ValidationException e) {
      log.warn("Validation error in list inventory: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while listing inventory: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error retrieving inventory list");
    } catch (Exception e) {
      log.error("Unexpected error while listing inventory: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Failed to retrieve inventory list");
    }
  }

  public InventoryListResponse search(String shopId, Map<String, String> query) {
    if (usePipelineEngine()) {
      inventoryValidator.validateShopId(shopId);
      com.inventory.product.search.SearchFieldCatalogService.ShopSearchContext ctx =
          searchEngine.context(shopId);
      com.inventory.product.rest.dto.request.SearchRequest request =
          com.inventory.product.search.LegacySearchQueryTranslator.translate(query, ctx);
      com.inventory.product.rest.dto.response.SearchResponse response =
          searchEngine.search(shopId, request, this::toSummariesWithExtensions);
      return inventoryMapper.toInventoryListResponse(response.data(), response.page());
    }
    InventorySearchQueryParser.Parsed parsed = InventorySearchQueryParser.parse(query);
    return search(
        shopId,
        parsed.q(),
        parsed.fieldFilters(),
        parsed.sort(),
        parsed.limit(),
        parsed.cursor(),
        parsed.includeZeroStock(),
        parsed.page());
  }

  /** Advanced search: {@code POST /inventory/search} (advanced-product-search R2.1). */
  public com.inventory.product.rest.dto.response.SearchResponse searchAdvanced(
      String shopId, com.inventory.product.rest.dto.request.SearchRequest request) {
    inventoryValidator.validateShopId(shopId);
    return searchEngine.search(shopId, request, this::toSummariesWithExtensions);
  }

  private boolean usePipelineEngine() {
    return !"legacy".equalsIgnoreCase(searchEngineMode == null ? "" : searchEngineMode.trim());
  }

  public InventoryListResponse search(
      String shopId,
      String query,
      Map<String, String> filters,
      String sort,
      Integer limit,
      String cursor) {
    return search(shopId, query, filters, sort, limit, cursor, true, 0);
  }

  /**
   * @param includeZeroStock when false, sold-out lots are left out of the results. Scan &amp; Sell
   *     and Product Search pass false so the counter is not offered stock that cannot be sold.
   */
  public InventoryListResponse search(
      String shopId,
      String query,
      Map<String, String> filters,
      String sort,
      Integer limit,
      String cursor,
      boolean includeZeroStock) {
    return search(shopId, query, filters, sort, limit, cursor, includeZeroStock, 0);
  }

  public InventoryListResponse search(
      String shopId,
      String query,
      Map<String, String> filters,
      String sort,
      Integer limit,
      String cursor,
      boolean includeZeroStock,
      int page) {
    try {
      inventoryValidator.validateShopId(shopId);
      boolean hasQuery = StringUtils.hasText(query);
      boolean hasFilters = filters != null && !filters.isEmpty();
      if (!hasQuery && !hasFilters) {
        throw new ValidationException("Search query or filters are required");
      }

      log.debug(
          "Searching inventory for shop: {} q={} filters={} sort={} cursor={} includeZeroStock={}",
          shopId,
          query,
          filters,
          sort,
          cursor,
          includeZeroStock);

      int effectiveLimit = limit != null && limit > 0 ? Math.min(limit, 200) : 50;
      int pageNum = Math.max(page, 0);
      int skip = pageNum * effectiveLimit;
      InventoryVerticalSearchHandler.VerticalSearchPage searchPage =
          inventoryVerticalSearchHandler.searchPage(
              shopId,
              hasQuery ? query.trim() : null,
              filters != null ? filters : Map.of(),
              sort,
              effectiveLimit,
              cursor,
              skip,
              includeZeroStock);

      List<InventorySummaryDto> summaries =
          toSummariesWithExtensions(shopId, searchPage.items());

      long totalItems = searchPage.totalMatched();
      int totalPages =
          totalItems > 0 ? (int) Math.ceil((double) totalItems / effectiveLimit) : 0;
      PageMeta pageMeta = new PageMeta(pageNum, effectiveLimit, totalItems, totalPages);

      InventoryListResponse response = inventoryMapper.toInventoryListResponse(summaries, pageMeta);
      if (StringUtils.hasText(searchPage.nextCursor())) {
        response.setMeta(Map.of("nextCursor", searchPage.nextCursor()));
      }
      return response;

    } catch (ValidationException e) {
      log.warn("Validation error in search inventory: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while searching inventory: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error searching inventory");
    } catch (Exception e) {
      log.error("Unexpected error while searching inventory: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Failed to search inventory");
    }
  }

  @Transactional(readOnly = true)
  public InventoryExpiryBucketsResponse getExpiryBuckets(String shopId, Integer expiringSoonDays) {
    inventoryValidator.validateShopId(shopId);
    int days = expiringSoonDays != null && expiringSoonDays > 0 ? expiringSoonDays : 30;
    return inventoryVerticalExpiryHandler.getExpiryBuckets(shopId, days);
  }

  @Transactional(readOnly = true)
  public List<InventoryDetailResponse> getByIds(List<String> inventoryIds, String shopId) {
    inventoryValidator.validateShopId(shopId);
    if (inventoryIds == null || inventoryIds.isEmpty()) {
      return List.of();
    }

    List<String> normalizedIds = inventoryIds.stream()
        .filter(StringUtils::hasText)
        .map(String::trim)
        .distinct()
        .toList();
    if (normalizedIds.isEmpty()) {
      return List.of();
    }

    List<Inventory> inventories = inventoryRepository.findByIdIn(normalizedIds);
    Map<String, Inventory> inventoryById = inventories.stream()
        .filter(inv -> shopId.equals(inv.getShopId()))
        .collect(Collectors.toMap(Inventory::getId, inv -> inv, (a, b) -> a));

    List<InventoryDetailResponse> out = new ArrayList<>();
    List<Inventory> ordered = new ArrayList<>();
    for (String id : normalizedIds) {
      Inventory inv = inventoryById.get(id);
      if (inv != null) {
        ordered.add(inv);
        out.add(enrichPackagingOnDetail(inventoryMapper.toDetail(inv)));
      }
    }
    inventoryVerticalExtensionHandler.mergeDetails(shopId, ordered, out);
    return out;
  }

  public InventoryDetailResponse getLot(String lotId) {
    try {
      // Validate lotId
      inventoryValidator.validateLotId(lotId);

      log.debug("Getting inventory lot: {}", lotId);

      // Find inventory by ID
      Inventory inventory = inventoryRepository.findById(lotId)
          .orElseThrow(() -> new ResourceNotFoundException("Inventory lot", "lotId", lotId));
      return toDetailWithExtensions(inventory.getShopId(), inventory);

    } catch (ResourceNotFoundException e) {
      log.warn("Inventory lot not found: {}", lotId);
      throw e;
    } catch (ValidationException e) {
      log.warn("Validation error in get lot: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while getting inventory lot: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error retrieving inventory lot");
    } catch (Exception e) {
      log.error("Unexpected error while getting inventory lot: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Failed to retrieve inventory lot");
    }
  }

  /**
   * Latest registered inventory lot for a catalog product. Used by the registration UI to prefill
   * pricing and vertical extension fields from the previous stock-in.
   */
  @Transactional(readOnly = true)
  public Optional<InventoryDetailResponse> getLastInventoryByProductId(
      String shopId, String productId) {
    inventoryValidator.validateShopId(shopId);
    if (!StringUtils.hasText(productId)) {
      return Optional.empty();
    }
    return inventoryRepository
        .findFirstByShopIdAndProductIdOrderByCreatedAtDesc(shopId, productId.trim())
        .map(inv -> toDetailWithExtensions(shopId, inv));
  }

  /**
   * List all lots for a shop.
   *
   * @param shopId the shop ID
   * @param searchQuery optional search query to filter lots
   * @return list of lot summaries
   */
  @Transactional(readOnly = true)
  public LotListResponse listLots(String shopId, String searchQuery, int page, int size) {
    try {
      // Validate shopId
      inventoryValidator.validateShopId(shopId);

      log.debug("Listing lots for shop: {} with search: {}", shopId, searchQuery);
      PageRequest pageable = PageRequest.of(page, size);
      // Get all inventories for the shop
      List<Inventory> inventories = inventoryRepository.findByShopId(shopId, pageable);

      // Filter by search query if provided
      if (StringUtils.hasText(searchQuery)) {
        String searchLower = searchQuery.trim().toLowerCase();
        inventories = inventories.stream()
            .filter(inv -> inv.getLotId() != null && 
                inv.getLotId().toLowerCase().contains(searchLower))
            .toList();
      }

      // Group by lotId and build summaries
      Map<String, List<Inventory>> lotGroups = inventories.stream()
          .filter(inv -> inv.getLotId() != null && !inv.getLotId().trim().isEmpty())
          .collect(java.util.stream.Collectors.groupingBy(Inventory::getLotId));

      List<LotSummaryDto> summaries = lotGroups.entrySet().stream()
          .map(entry -> {
            String lotId = entry.getKey();
            List<Inventory> lotInventories = entry.getValue();

            // Calculate summary data
            Integer productCount = lotInventories.size();
            Instant createdAt = lotInventories.stream()
                .map(Inventory::getCreatedAt)
                .filter(created -> created != null)
                .min(Instant::compareTo)
                .orElse(Instant.now());
            Instant lastUpdated = lotInventories.stream()
                .map(Inventory::getUpdatedAt)
                .filter(updated -> updated != null)
                .max(Instant::compareTo)
                .orElse(createdAt);
            String firstProductName = lotInventories.stream()
                .map(Inventory::getName)
                .filter(name -> name != null && !name.trim().isEmpty())
                .findFirst()
                .orElse(null);

            LotSummaryDto dto = new LotSummaryDto();
            dto.setLotId(lotId);
            dto.setProductCount(productCount);
            dto.setCreatedAt(createdAt);
            dto.setLastUpdated(lastUpdated);
            dto.setFirstProductName(firstProductName);
            return dto;
          })
          .sorted((a, b) -> {
            // Sort by lastUpdated descending
            if (a.getLastUpdated() == null && b.getLastUpdated() == null) return 0;
            if (a.getLastUpdated() == null) return 1;
            if (b.getLastUpdated() == null) return -1;
            return b.getLastUpdated().compareTo(a.getLastUpdated());
          })
          .toList();

      long totalItems = inventoryRepository.countByShopId(shopId);
      int totalPages = (int) Math.ceil((double) totalItems / size);

      PageMeta pageMeta = new PageMeta(page, size, totalItems, totalPages);
      return inventoryMapper.toLotListResponse(summaries, pageMeta);

    } catch (ValidationException e) {
      log.warn("Validation error in list lots: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while listing lots: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error retrieving lots list");
    } catch (Exception e) {
      log.error("Unexpected error while listing lots: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Failed to retrieve lots list");
    }
  }

  /**
   * Get details of a specific lot including all products in that lot.
   *
   * @param lotId the lot ID
   * @param shopId the shop ID (for authorization)
   * @return lot details with all products
   */
  @Transactional(readOnly = true)
  public LotDetailDto getLotDetails(String lotId, String shopId) {
    try {
      // Validate inputs
      inventoryValidator.validateLotId(lotId);
      inventoryValidator.validateShopId(shopId);

      log.debug("Getting lot details for lotId: {} in shop: {}", lotId, shopId);

      // Find all inventories with this lotId in the shop
      List<Inventory> inventories = inventoryRepository.findByShopIdAndLotId(shopId, lotId);

      if (inventories.isEmpty()) {
        throw new ResourceNotFoundException("Lot", "lotId", lotId);
      }

      List<InventorySummaryDto> items = toSummariesWithExtensions(shopId, inventories);

      // Calculate totals
      Integer totalProductCount = inventories.size();
      Integer totalCurrentCount = inventories.stream()
          .mapToInt(this::getCurrentBaseCount)
          .sum();

      // Get timestamps from first inventory
      Inventory firstInventory = inventories.get(0);
      Instant createdAt = firstInventory.getCreatedAt() != null 
          ? firstInventory.getCreatedAt() 
          : Instant.now();
      
      Instant lastUpdated = inventories.stream()
          .map(Inventory::getUpdatedAt)
          .filter(updatedAt -> updatedAt != null)
          .max(Instant::compareTo)
          .orElse(createdAt);

      // Build response
      LotDetailDto lotDetail = new LotDetailDto();
      lotDetail.setLotId(lotId);
      lotDetail.setShopId(shopId);
      lotDetail.setCreatedAt(createdAt);
      lotDetail.setLastUpdated(lastUpdated);
      lotDetail.setItems(items);
      lotDetail.setTotalProductCount(totalProductCount);
      lotDetail.setTotalCurrentCount(totalCurrentCount);

      return lotDetail;

    } catch (ResourceNotFoundException e) {
      log.warn("Lot not found: {} in shop: {}", lotId, shopId);
      throw e;
    } catch (ValidationException e) {
      log.warn("Validation error in get lot details: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while getting lot details: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error retrieving lot details");
    } catch (Exception e) {
      log.error("Unexpected error while getting lot details: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Failed to retrieve lot details");
    }
  }

  /**
   * Search lots by lotId query.
   *
   * @param shopId the shop ID
   * @param query the search query
   * @return list of matching lot summaries
   */
  @Transactional(readOnly = true)
  public LotListResponse searchLots(String shopId, String query, int page, int size) {
    try {
      // Validate inputs
      inventoryValidator.validateShopId(shopId);
      if (query == null || query.trim().isEmpty()) {
        throw new ValidationException("Search query is required");
      }

      log.debug("Searching lots for shop: {} with query: {}", shopId, query);

      return listLots(shopId, query.trim(), page, size);

    } catch (ValidationException e) {
      log.warn("Validation error in search lots: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while searching lots: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error searching lots");
    } catch (Exception e) {
      log.error("Unexpected error while searching lots: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Failed to search lots");
    }
  }

  /**
   * Determine lotId: if provided, validate it exists for the shop or validate format and uniqueness;
   * otherwise generate new one.
   *
   * @param providedLotId the lotId provided in request (can be null)
   * @param shopId the shop ID
   * @return the lotId to use
   */
  private String determineLotId(String providedLotId, String shopId) {
    // If lotId is provided, validate format and check uniqueness per shop
    if (StringUtils.hasText(providedLotId)) {
      String trimmedLotId = providedLotId.trim();
      
      // Validate format
      inventoryValidator.validateLotIdFormat(trimmedLotId);
      
      return trimmedLotId;
    }

    // Generate new lotId - ensure uniqueness per shop
    String newLotId = generateUniqueLotId(shopId);
    log.debug("Generated new lotId: {} for shop: {}", newLotId, shopId);
    return newLotId;
  }

  /**
   * Generate a unique lotId for the shop.
   * Format: LOT-{timestamp}-{randomUUID}
   * Ensures uniqueness within the shop.
   *
   * @param shopId the shop ID
   * @return generated unique lotId
   */
  private String generateUniqueLotId(String shopId) {
    String timestamp = java.time.LocalDateTime.now().format(
        java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
    String random = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    return "LOT-" + timestamp + "-" + random;
  }

  /**
   * Validate that vendorId exists and is linked to the shop.
   *
   * @param vendorId the vendor ID to validate
   * @param shopId the shop ID
   */
  private void validateVendorId(String vendorId, String shopId) {
    if (!shopVendorRepository.existsByShopIdAndVendorId(shopId, vendorId.trim())) {
      throw new ValidationException("Vendor with ID " + vendorId + " is not associated with shop " + shopId);
    }
  }


  @Transactional(readOnly = true)
  public InventoryListResponse getLowStockItems(String shopId, int page, int size) {

    inventoryValidator.validateShopId(shopId);

    PageRequest pageable = PageRequest.of(page, size);

    List<Inventory> inventories = inventoryRepository.findByShopId(shopId, pageable);
    List<InventorySummaryDto> lowStock = new ArrayList<>();
    List<Inventory> lowStockInventories = new ArrayList<>();
    for (Inventory inv : inventories) {
      int threshold = inv.getThresholdCount() != null ? inv.getThresholdCount() : 50;
      int current = getCurrentBaseCount(inv);
      if (current <= threshold) {
        InventorySummaryDto dto = enrichPackagingOnSummary(inventoryMapper.toSummary(inv));
        dto.setThresholdCount(threshold);
        lowStock.add(dto);
        lowStockInventories.add(inv);
      }
    }
    inventoryVerticalExtensionHandler.mergeSummaries(shopId, lowStockInventories, lowStock);

    long totalItems = inventoryRepository.countByShopId(shopId);
    int totalPages = (int) Math.ceil((double) totalItems / size);

    PageMeta pageMeta = new PageMeta(page, size, totalItems, totalPages);

    return inventoryMapper.toInventoryListResponse(lowStock, pageMeta);
  }

  /**
   * Update inventory by ID.
   * 
   * @param inventoryId the inventory ID (mandatory)
   * @param request the update request containing optional fields
   * @param shopId the shop ID for authorization
   * @param userId the user making the change; checked for the grant to edit generated rates
   * @return updated inventory detail response
   */
  @Transactional
  public InventoryDetailResponse update(String inventoryId, UpdateInventoryRequest request, String shopId,
      String userId) {
    try {
      inventoryValidator.validateShopId(shopId);
      if (inventoryId == null || inventoryId.trim().isEmpty()) {
        throw new ValidationException("Inventory ID is required");
      }

      log.debug("Updating inventory with ID: {} for shop: {}", inventoryId, shopId);

      // Find inventory
      Inventory inventory = inventoryRepository.findById(inventoryId)
          .orElseThrow(() -> new ResourceNotFoundException("Inventory", "id", inventoryId));

      // Verify inventory belongs to the shop
      if (!shopId.equals(inventory.getShopId())) {
        throw new ValidationException("Inventory does not belong to the authenticated shop");
      }

      // A deal type sent without its deal is checked against the stored one first, so it can
      // never replace the stored deal with an empty one.
      SchemeUpdateUtils.dropOrRefuseTypeOnlyChanges(request, inventory);
      inventoryValidator.validateUpdateRequest(request);
      inventoryValidator.validateHsnKept(request, inventory.getBillingMode());

      inventoryVerticalValidationHandler.validateUpdate(shopId, inventory, request);
      int previousPackFactor = LotPackaging.factor(inventory.getUnitConversions());

      // Product details - only update when provided
      if (request.getBarcode() != null) inventory.setBarcode(request.getBarcode());
      if (request.getName() != null) inventory.setName(request.getName());
      if (request.getDescription() != null) inventory.setDescription(request.getDescription());
      if (request.getCompanyName() != null) inventory.setCompanyName(request.getCompanyName());
      if (request.getBusinessType() != null) inventory.setBusinessType(request.getBusinessType());
      if (request.getLocation() != null) inventory.setLocation(request.getLocation());

      // Inventory attributes (extension-schema fields: batchNo, expiryDate, sport, … → extension only)
      if (request.getHsn() != null) inventory.setHsn(request.getHsn());
      if (request.getVendorId() != null) inventory.setVendorId(request.getVendorId());
      if (request.getThresholdCount() != null) inventory.setThresholdCount(request.getThresholdCount());
      if (request.getBillingMode() != null) inventory.setBillingMode(normalizeBillingMode(request.getBillingMode()));

      if (request.getItemType() != null) {
        inventory.setItemType(request.getItemType());
        inventory.setItemTypeDegree(request.getItemTypeDegree());
      }
      if (request.getDiscountApplicable() != null) inventory.setDiscountApplicable(request.getDiscountApplicable());
      // Set at stock-in only; an unchanged day may be resent, a new one is rejected.
      inventoryValidator.validatePurchaseDateUnchanged(request.getPurchaseDate(), inventory.getPurchaseDate());

      if (request.getSchemeType() != null) {
        inventory.setSchemeType(request.getSchemeType());
        inventory.setSchemePercentage(request.getSchemePercentage());
        if (request.getSchemePayFor() != null || request.getSchemeFree() != null) {
          inventory.setSchemePayFor(request.getSchemePayFor() != null ? request.getSchemePayFor() : 0);
          inventory.setSchemeFree(request.getSchemeFree() != null ? request.getSchemeFree() : 0);
          inventory.setScheme(null);
        } else {
          inventory.setScheme(request.getScheme());
        }
      }
      applyClearFields(inventory, request.getClearFields());

      if (request.getBaseUnit() != null) {
        String normalizedBaseUnit = normalizeUnitName(request.getBaseUnit());
        inventory.setBaseUnit(normalizedBaseUnit);
        UnitConversion sourceConversion = request.getUnitConversions() != null
            ? request.getUnitConversions()
            : inventory.getUnitConversions();
        inventory.setUnitConversions(normalizeUnitConversion(sourceConversion, normalizedBaseUnit));
      } else if (request.getUnitConversions() != null) {
        inventory.setUnitConversions(normalizeUnitConversion(
            request.getUnitConversions(),
            normalizeUnitName(inventory.getBaseUnit())));
      }

      boolean packagingRequested =
          request.getBaseUnit() != null || request.getUnitConversions() != null;
      int requestedPackFactor = LotPackaging.factor(inventory.getUnitConversions());
      if (packagingRequested && requestedPackFactor != previousPackFactor) {
        // Before product resolution, so a rejected edit never forks a product.
        assertLotStockUntouched(inventory, shopId);
      }

      // Identity edits are not persisted on the inventory doc; re-resolve the catalog product so an
      // identity change forks/links a new product while unchanged identity keeps the same one.
      boolean barcodeCleared =
          request.getClearFields() != null && request.getClearFields().contains("barcode");
      String previousProductId = inventory.getProductId();
      Instant resolvingAt = Instant.now();
      String resolvedProductId = productService.resolveForRegistration(
          inventory.getProductId(), inventory, shopId, barcodeCleared);
      inventory.setProductId(resolvedProductId);
      try {
        adoptProductPackaging(inventory, shopId);
        int newPackFactor = LotPackaging.factor(inventory.getUnitConversions());
        if (newPackFactor != previousPackFactor) {
          assertLotStockUntouched(inventory, shopId);
          rebaseCountsFromDisplay(inventory, newPackFactor);
        }

        // Update updatedAt timestamp
        inventory.setUpdatedAt(Instant.now());

        inventory = inventoryRepository.save(inventory);
      } catch (RuntimeException e) {
        // The lot was not saved, so it still points at its old product. A product created for
        // this edit is left with no lot and the lot's barcode: delete it, then report the error.
        discardProductCreatedFor(inventoryId, resolvedProductId, previousProductId, resolvingAt,
            shopId);
        throw e;
      }
      // An identity edit (e.g. a rename) moved the lot to another product: drop the old one when
      // no lot or estimate uses it any more, so it cannot print a second sticker for the code.
      // The lot is already saved, so a failed clean-up only leaves the old product behind.
      try {
        productService.retireIfUnused(previousProductId, inventory.getProductId(), shopId);
      } catch (RuntimeException e) {
        log.warn("Could not retire product {} after editing lot {}: {}",
            previousProductId, inventoryId, e.getMessage());
      }
      // Saving just wrote the request's prices to the pricing record (InventoryPricingWriteAspect);
      // re-read it so the response carries the stored prices, not those loaded before the update.
      inventoryPricingReadHandler.enrich(inventory);
      inventoryVerticalExtensionHandler.persistAfterUpdate(shopId, inventory, request);
      log.info("Successfully updated inventory with ID: {}", inventoryId);

      if (metrics != null) {
        metrics.record(ProductMetricsConstants.INVENTORY_OPERATION, 1, "module", ProductMetricsConstants.MODULE, "operation", "update");
        metrics.record(ProductMetricsConstants.INVENTORY_ITEMS_ADDED, 1, "module", ProductMetricsConstants.MODULE);
      }

      return toDetailWithExtensions(shopId, inventory);

    } catch (ValidationException | ResourceNotFoundException e) {
      log.warn("Update inventory validation failed: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while updating inventory: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error updating inventory");
    } catch (BaseException e) {
      // e.g. ACCESS_DENIED from a rate edit without the grant: keep its code, not a 500.
      log.warn("Update inventory failed: {}", e.getMessage());
      throw e;
    } catch (Exception e) {
      log.error("Unexpected error while updating inventory: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }
  }

  /**
   * Undoes the product a failed lot edit created ({@link ProductService#discardIfCreatedSince}).
   * Best-effort: a failure here is logged so the edit's own error still reaches the caller.
   */
  private void discardProductCreatedFor(String inventoryId, String createdProductId,
      String lotProductId, Instant since, String shopId) {
    try {
      productService.discardIfCreatedSince(createdProductId, lotProductId, since, shopId);
    } catch (RuntimeException e) {
      log.warn("Could not discard product {} after the edit of lot {} failed: {}",
          createdProductId, inventoryId, e.getMessage());
    }
  }

  /**
   * Nulls the fields named in clearFields (validated by InventoryValidator). Identity fields then
   * re-resolve the catalog product like any other identity edit; pricing fields are cleared in the
   * pricing record by InventoryPricingWriteHandler and nulled here for the response.
   */
  private void applyClearFields(Inventory inventory, java.util.Set<String> clearFields) {
    if (clearFields == null) {
      return;
    }
    for (String field : clearFields) {
      switch (field) {
        case "barcode" -> inventory.setBarcode(null);
        case "description" -> inventory.setDescription(null);
        case "companyName" -> inventory.setCompanyName(null);
        case "location" -> inventory.setLocation(null);
        case "hsn" -> inventory.setHsn(null);
        case "discountApplicable" -> inventory.setDiscountApplicable(null);
        case "thresholdCount" -> inventory.setThresholdCount(null);
        case PricingClearFields.SALE_ADDITIONAL_DISCOUNT -> inventory.setSaleAdditionalDiscount(null);
        case PricingClearFields.PURCHASE_ADDITIONAL_DISCOUNT ->
            inventory.setPurchaseAdditionalDiscount(null);
        case PricingClearFields.SALE_SCHEME -> {
          inventory.setSchemeType(null);
          inventory.setScheme(null);
          inventory.setSchemePayFor(null);
          inventory.setSchemeFree(null);
          inventory.setSchemePercentage(null);
        }
        case PricingClearFields.PURCHASE_SCHEME -> {
          inventory.setPurchaseSchemeType(null);
          inventory.setPurchaseSchemePayFor(null);
          inventory.setPurchaseSchemeFree(null);
          inventory.setPurchaseSchemePercentage(null);
        }
        default -> { /* refused by InventoryValidator */ }
      }
    }
  }

  private String normalizeUnitName(String unit) {
    if (!StringUtils.hasText(unit)) {
      return PackagingUnitService.normalizeUqc("UNT");
    }
    return PackagingUnitService.normalizeUqc(unit);
  }

  private UnitConversion resolveUnitConversionForCreate(
      CreateInventoryRequest request,
      String normalizedBaseUnit) {
    if (request.getUnitsPerPack() != null && request.getUnitsPerPack() > 0) {
      return packagingUnitService.buildUnitConversion(normalizedBaseUnit, request.getUnitsPerPack());
    }
    return normalizeUnitConversion(request.getUnitConversions(), normalizedBaseUnit);
  }

  private InventoryDetailResponse toDetailWithExtensions(String shopId, Inventory inventory) {
    // Belt-and-suspenders: hydrate catalog identity even if the read AOP is disabled in prod.
    inventoryProductReadHandler.enrich(inventory);
    InventoryDetailResponse detail =
        enrichPackagingOnDetail(inventoryMapper.toDetail(inventory));
    return inventoryVerticalExtensionHandler.mergeDetail(shopId, inventory, detail);
  }

  private List<InventorySummaryDto> toSummariesWithExtensions(
      String shopId, List<Inventory> inventories) {
    if (inventories == null || inventories.isEmpty()) {
      return List.of();
    }
    inventoryProductReadHandler.enrich(inventories);
    List<InventorySummaryDto> summaries =
        inventories.stream()
            .map(inventoryMapper::toSummary)
            .map(this::enrichPackagingOnSummary)
            .toList();
    inventoryVerticalExtensionHandler.mergeSummaries(shopId, inventories, summaries);
    applyAvailableStockToSummaries(shopId, summaries);
    return summaries;
  }

  /** Subtract open sale quotation reservations so sell/search shows shop-wide available stock. */
  private void applyAvailableStockToSummaries(
      String shopId, List<InventorySummaryDto> summaries) {
    if (summaries == null || summaries.isEmpty()) {
      return;
    }
    Map<String, Integer> reservedByLot =
        quotationService.quotedBaseQuantitiesForLots(
            shopId,
            null,
            summaries.stream()
                .filter(s -> s != null && StringUtils.hasText(s.getId()))
                .map(InventorySummaryDto::getId)
                .toList());
    for (InventorySummaryDto summary : summaries) {
      if (summary == null || !StringUtils.hasText(summary.getId())) {
        continue;
      }
      int currentBase = resolveSummaryCurrentBaseCount(summary);
      int reserved = reservedByLot.getOrDefault(summary.getId().trim(), 0);
      int availableBase = Math.max(0, currentBase - reserved);
      summary.setAvailableBaseCount(availableBase);
      summary.setAvailableCount(baseToDisplayCount(availableBase, summary));
    }
  }

  private int resolveSummaryCurrentBaseCount(InventorySummaryDto summary) {
    if (summary.getCurrentBaseCount() != null) {
      return summary.getCurrentBaseCount();
    }
    if (summary.getCurrentCount() == null) {
      return 0;
    }
    int factor = resolveSummaryDisplayToBaseFactor(summary);
    return summary.getCurrentCount()
        .multiply(BigDecimal.valueOf(factor))
        .setScale(0, RoundingMode.HALF_UP)
        .intValue();
  }

  private int resolveSummaryDisplayToBaseFactor(InventorySummaryDto summary) {
    UnitConversion conversion = summary.getUnitConversions();
    if (conversion != null && conversion.getFactor() != null && conversion.getFactor() > 0) {
      return conversion.getFactor();
    }
    if (summary.getUnitsPerPack() != null && summary.getUnitsPerPack() > 0) {
      return summary.getUnitsPerPack();
    }
    return 1;
  }

  private BigDecimal baseToDisplayCount(int baseCount, InventorySummaryDto summary) {
    int factor = resolveSummaryDisplayToBaseFactor(summary);
    if (factor <= 1) {
      return BigDecimal.valueOf(baseCount);
    }
    return BigDecimal.valueOf(baseCount)
        .divide(BigDecimal.valueOf(factor), 3, RoundingMode.HALF_UP);
  }

  private List<InventorySummaryDto> sortSummariesByExpirySoonest(
      List<InventorySummaryDto> summaries) {
    if (summaries == null || summaries.size() <= 1) {
      return summaries;
    }
    return summaries.stream()
        .sorted(
            (a, b) -> {
              Instant ea = VerticalFieldsReader.expiryDateFrom(a.getVerticalFields());
              Instant eb = VerticalFieldsReader.expiryDateFrom(b.getVerticalFields());
              if (ea == null && eb == null) {
                return 0;
              }
              if (ea == null) {
                return 1;
              }
              if (eb == null) {
                return -1;
              }
              return ea.compareTo(eb);
            })
        .toList();
  }

  private InventorySummaryDto enrichPackagingOnSummary(InventorySummaryDto dto) {
    if (dto == null || !StringUtils.hasText(dto.getBaseUnit())) {
      return dto;
    }
    var def = packagingUnitService.resolveDefinition(dto.getBaseUnit());
    dto.setUqc(def.getUqc());
    dto.setSellUnitRule(def.getSellUnitRule());
    dto.setUnitsPerPack(packagingUnitService.resolveUnitsPerPack(dto.getUnitConversions()));
    dto.setPackUnitUqc(packagingUnitService.resolvePackUnitUqc(dto.getUnitConversions()));
    dto.setAvailableUnits(
        packagingUnitService.mapAvailableUnitsForSale(dto.getBaseUnit(), dto.getUnitConversions()));
    return dto;
  }

  private InventoryDetailResponse enrichPackagingOnDetail(InventoryDetailResponse dto) {
    if (dto == null || !StringUtils.hasText(dto.getBaseUnit())) {
      return dto;
    }
    var def = packagingUnitService.resolveDefinition(dto.getBaseUnit());
    dto.setUqc(def.getUqc());
    dto.setSellUnitRule(def.getSellUnitRule());
    dto.setUnitsPerPack(packagingUnitService.resolveUnitsPerPack(dto.getUnitConversions()));
    dto.setPackUnitUqc(packagingUnitService.resolvePackUnitUqc(dto.getUnitConversions()));
    dto.setAvailableUnits(
        packagingUnitService.mapAvailableUnitsForSale(dto.getBaseUnit(), dto.getUnitConversions()));
    return dto;
  }

  private UnitConversion normalizeUnitConversion(UnitConversion rawConversion, String normalizedBaseUnit) {
    if (rawConversion == null) {
      return null;
    }
    if (!StringUtils.hasText(rawConversion.getUnit()) || rawConversion.getFactor() == null) {
      return null;
    }
    String normalizedUnit = normalizeUnitName(rawConversion.getUnit());
    if (normalizedUnit.equals(normalizedBaseUnit)) {
      return null;
    }
    return new UnitConversion(normalizedUnit, rawConversion.getFactor());
  }

  private int getCurrentBaseCount(Inventory inventory) {
    if (inventory.getCurrentBaseCount() != null) {
      return inventory.getCurrentBaseCount();
    }
    if (inventory.getCurrentCount() == null) {
      return 0;
    }
    int factor = 1;
    UnitConversion conversion = inventory.getUnitConversions();
    if (conversion != null && conversion.getFactor() != null && conversion.getFactor() > 0) {
      factor = conversion.getFactor();
    }
    return inventory.getCurrentCount()
        .multiply(BigDecimal.valueOf(factor))
        .setScale(0, RoundingMode.HALF_UP)
        .intValue();
  }

  /**
   * Make the lot's packaging match its catalog product, since every read hydrates packaging from
   * the product. Identity matching includes the pack factor, so a mismatch is not expected.
   */
  private void adoptProductPackaging(Inventory inventory, String shopId) {
    productService.findInShop(shopId, inventory.getProductId()).ifPresent(product -> {
      if (LotPackaging.factor(product.getUnitConversions())
          != LotPackaging.factor(inventory.getUnitConversions())) {
        log.warn(
            "Lot packaging {} differs from product {} packaging {} in shop {}; using the product's",
            LotPackaging.describe(inventory.getBaseUnit(), inventory.getUnitConversions()),
            product.getId(),
            LotPackaging.describe(product.getBaseUnit(), product.getUnitConversions()),
            shopId);
      }
      inventory.setBaseUnit(product.getBaseUnit());
      inventory.setUnitConversions(product.getUnitConversions());
    });
  }

  /**
   * Sale, refund and return lines store base quantities, so a lot's base counts can only be
   * re-derived while nothing references them.
   */
  private void assertLotStockUntouched(Inventory inventory, String shopId) {
    int sold = inventory.getSoldBaseCount() != null ? inventory.getSoldBaseCount() : 0;
    boolean moved = sold > 0
        || !java.util.Objects.equals(inventory.getCurrentBaseCount(), inventory.getReceivedBaseCount());
    int reserved = quotationService
        .quotedBaseQuantitiesForLots(shopId, null, List.of(inventory.getId()))
        .getOrDefault(inventory.getId(), 0);
    if (moved || reserved > 0) {
      throw new ValidationException(
          "Packaging can't be changed on a lot that already has sales, returns or open quotations;"
              + " register the stock as a new lot instead");
    }
  }

  private void rebaseCountsFromDisplay(Inventory inventory, int packFactor) {
    inventory.setReceivedBaseCount(LotPackaging.toBase(inventory.getReceivedCount(), packFactor));
    inventory.setCurrentBaseCount(LotPackaging.toBase(inventory.getCurrentCount(), packFactor));
    inventory.setSoldBaseCount(LotPackaging.toBase(inventory.getSoldCount(), packFactor));
  }

  private int toBaseQuantityFromDisplay(int displayQuantity, Inventory inventory) {
    int factor = 1;
    UnitConversion conversion = inventory.getUnitConversions();
    if (conversion != null && conversion.getFactor() != null && conversion.getFactor() > 0) {
      factor = conversion.getFactor();
    }
    return Math.multiplyExact(displayQuantity, factor);
  }

  private BillingMode normalizeBillingMode(BillingMode billingMode) {
    return billingMode != null ? billingMode : BillingMode.REGULAR;
  }

}
