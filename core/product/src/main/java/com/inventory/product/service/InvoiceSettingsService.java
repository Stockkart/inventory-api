package com.inventory.product.service;

import com.inventory.documentservice.api.PrinterType;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.rest.dto.InvoiceItem;
import com.inventory.documentservice.service.DocumentService;
import com.inventory.product.assets.ShopAssetStore;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.branding.BrandingAssetKeys;
import com.inventory.product.branding.BrandingImage;
import com.inventory.product.branding.BrandingImageIntake;
import com.inventory.product.branding.BrandingKind;
import com.inventory.product.branding.InvoiceBrandingMapper;
import com.inventory.product.branding.ShopBrandingService;
import com.inventory.product.domain.model.InvoiceBranding;
import com.inventory.product.domain.model.InvoiceFieldVisibility;
import com.inventory.product.domain.model.InvoiceSettingsDefaults;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.repository.ShopInvoiceSettingsRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.PreviewInvoiceSettingsRequest;
import com.inventory.product.rest.dto.request.UpdateInvoiceSettingsRequest;
import com.inventory.product.rest.dto.response.InvoiceSettingsResponse;
import com.inventory.common.util.AmountToWordsConverter;
import com.inventory.product.validation.ShopValidator;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.service.UserShopMembershipService;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

/**
 * Shop-level invoice template defaults and live PDF preview, and the shop's logo, signature and
 * watermark ("branding").
 *
 * <p>Any member of the shop may read the settings, the images and the preview, and change the
 * layout fields. Uploading or removing an image, or changing how one is shown, needs {@link
 * ShopPermissions#hasManagerAccess}: the owner, an admin or a manager. The shop is always the one
 * the caller is signed in to; image keys are built here from that shop and a random id.
 */
@Slf4j
@Service
public class InvoiceSettingsService {

  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

  private static final String BRANDING_EDIT_DENIED =
      "Only the owner, an admin or a manager can change the logo, signature and watermark";

  @Autowired
  private ShopInvoiceSettingsRepository settingsRepository;

  @Autowired
  private ShopRepository shopRepository;

  @Autowired
  private UserShopMembershipService membershipService;

  @Autowired
  private ShopValidator shopValidator;

  @Autowired
  private DocumentService documentService;

  @Autowired
  private ShopPermissions shopPermissions;

  @Autowired
  private ShopAssetStore assetStore;

  @Autowired
  private BrandingImageIntake imageIntake;

  @Autowired
  private ShopBrandingService shopBrandingService;

  public InvoiceSettingsResponse getSettings(String shopId, String userId) {
    shopValidator.validateShopAccess(membershipService.hasAccess(userId, shopId));
    return toResponse(resolvedDocument(shopId), canEditBranding(shopId, userId));
  }

  /**
   * The receipt roll this shop's kitchen tickets and counter slips print on: 2-inch when that is
   * its default printer, 3-inch for every other shop.
   */
  public PrinterType receiptRoll(String shopId) {
    return settingsRepository
        .findByShopId(shopId)
        .map(settings -> PrinterType.from(settings.getDefaultPrinterType()))
        .filter(PrinterType::isRoll)
        .orElse(PrinterType.THERMAL_3INCH);
  }

  public InvoiceSettingsResponse updateSettings(
      String shopId, String userId, UpdateInvoiceSettingsRequest request) {
    shopValidator.validateShopAccess(membershipService.hasAccess(userId, shopId));
    boolean canEditBranding = canEditBranding(shopId, userId);
    if (request == null) {
      return toResponse(resolvedDocument(shopId), canEditBranding);
    }
    // layout fields stay open to every member; branding choices are for owner, admin, manager
    if (request.getBranding() != null && !canEditBranding) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, BRANDING_EDIT_DENIED);
    }

    ShopInvoiceSettingsDocument doc =
        settingsRepository.findByShopId(shopId).orElseGet(() -> {
          ShopInvoiceSettingsDocument created = InvoiceSettingsDefaults.unsavedDefaults(shopId);
          return created;
        });

    if (StringUtils.hasText(request.getDefaultPrinterType())) {
      doc.setDefaultPrinterType(PrinterType.from(request.getDefaultPrinterType()).name());
    }
    if (request.getFooterNote() != null) {
      doc.setFooterNote(request.getFooterNote().trim());
    }
    if (request.getRegularFields() != null) {
      doc.setRegularFields(
          InvoiceSettingsDefaults.resolve(
              request.getRegularFields(), InvoiceSettingsDefaults.regularFields()));
    }
    if (request.getBasicFields() != null) {
      doc.setBasicFields(
          InvoiceSettingsDefaults.resolve(
              request.getBasicFields(), InvoiceSettingsDefaults.basicFields()));
    }
    if (request.getBranding() != null) {
      doc.setBranding(InvoiceBrandingMapper.applyChoices(doc.getBranding(), request.getBranding()));
    }

    doc.setShopId(shopId);
    doc.setUpdatedAt(Instant.now());
    doc.setUpdatedByUserId(userId);
    return toResponse(settingsRepository.save(doc), canEditBranding);
  }

  /**
   * Stores a new logo, signature or watermark for the shop, replacing the one before it.
   *
   * <p>The upload is checked and re-encoded by {@link BrandingImageIntake}, stored under a new
   * key, and only then recorded in the settings; the previous object is removed last, so a
   * failure part-way never leaves the settings pointing at a missing image. How the image is
   * shown is kept from before, or set to the defaults on a first upload.
   *
   * @param kindKey {@code logo}, {@code signature} or {@code watermark} (the URL segment)
   * @param file the uploaded part
   * @return the settings after the change
   * @throws BaseException {@code ACCESS_DENIED} (403) unless the caller is owner, admin or manager
   * @throws ResourceNotFoundException for any other {@code kindKey}
   * @throws ValidationException when the file is not an acceptable image
   */
  public InvoiceSettingsResponse uploadBrandingImage(
      String shopId, String userId, String kindKey, MultipartFile file) {
    shopValidator.validateShopAccess(membershipService.hasAccess(userId, shopId));
    requireBrandingEdit(shopId, userId);
    BrandingKind kind = requireKind(kindKey);

    BrandingImage image = imageIntake.process(readUpload(file), kind);
    String key = BrandingAssetKeys.newKey(shopId, kind, image.contentType());
    try {
      assetStore.put(key, image.bytes(), image.contentType());
    } catch (RuntimeException e) {
      log.error("Could not store {} image for shop {}: {}", kind.key, shopId, e.getMessage(), e);
      throw new BaseException(
          ErrorCode.INTERNAL_SERVER_ERROR, "The image could not be saved. Please try again.");
    }

    String previousKey;
    ShopInvoiceSettingsDocument saved;
    try {
      ShopInvoiceSettingsDocument doc =
          settingsRepository
              .findByShopId(shopId)
              .orElseGet(() -> InvoiceSettingsDefaults.unsavedDefaults(shopId));
      InvoiceBranding branding =
          doc.getBranding() != null ? doc.getBranding() : new InvoiceBranding();
      InvoiceBranding.Part part = InvoiceBrandingMapper.partOrNew(branding, kind);
      previousKey = part.getAssetKey();
      part.setAssetKey(key);
      part.setContentType(image.contentType());
      part.setWidth(image.width());
      part.setHeight(image.height());
      part.setBytes(image.bytes().length);
      // milliseconds, as MongoDB keeps them: the answer now equals the answer after a re-read
      part.setUpdatedAt(Instant.now().truncatedTo(ChronoUnit.MILLIS));
      doc.setBranding(branding);
      doc.setShopId(shopId);
      doc.setUpdatedAt(Instant.now());
      doc.setUpdatedByUserId(userId);
      saved = settingsRepository.save(doc);
    } catch (RuntimeException e) {
      // nothing points at the new object: do not leave it behind
      deleteAssetQuietly(key);
      throw e;
    }
    if (StringUtils.hasText(previousKey) && !previousKey.equals(key)) {
      deleteAssetQuietly(previousKey);
    }
    return toResponse(saved, true);
  }

  /**
   * Removes the shop's logo, signature or watermark: first from the settings (the image and how
   * it was shown), then the stored object. Nothing happens when there is none.
   *
   * @throws BaseException {@code ACCESS_DENIED} (403) unless the caller is owner, admin or manager
   * @throws ResourceNotFoundException for an unknown {@code kindKey}
   */
  public InvoiceSettingsResponse deleteBrandingImage(String shopId, String userId, String kindKey) {
    shopValidator.validateShopAccess(membershipService.hasAccess(userId, shopId));
    requireBrandingEdit(shopId, userId);
    BrandingKind kind = requireKind(kindKey);

    ShopInvoiceSettingsDocument doc = settingsRepository.findByShopId(shopId).orElse(null);
    InvoiceBranding.Part part =
        doc != null ? InvoiceBrandingMapper.part(doc.getBranding(), kind) : null;
    if (part == null) {
      return toResponse(
          doc != null ? doc : InvoiceSettingsDefaults.unsavedDefaults(shopId), true);
    }
    String key = part.getAssetKey();
    InvoiceBrandingMapper.clear(doc.getBranding(), kind);
    if (InvoiceBrandingMapper.isEmpty(doc.getBranding())) {
      doc.setBranding(null);
    }
    doc.setUpdatedAt(Instant.now());
    doc.setUpdatedByUserId(userId);
    ShopInvoiceSettingsDocument saved = settingsRepository.save(doc);
    if (StringUtils.hasText(key)) {
      deleteAssetQuietly(key);
    }
    return toResponse(saved, true);
  }

  /**
   * The stored image for any member of the shop (everyone who prints bills sees them).
   *
   * @return the bytes with the content type recorded at upload ({@code image/png} or {@code image/jpeg})
   * @throws ResourceNotFoundException when the kind is unknown or the shop has no such image
   */
  public StoredAsset getBrandingImage(String shopId, String userId, String kindKey) {
    shopValidator.validateShopAccess(membershipService.hasAccess(userId, shopId));
    BrandingKind kind = requireKind(kindKey);

    InvoiceBranding.Part part =
        settingsRepository
            .findByShopId(shopId)
            .map(doc -> InvoiceBrandingMapper.part(doc.getBranding(), kind))
            .orElse(null);
    // the key and type were written by uploadBrandingImage; anything else is treated as absent
    if (!InvoiceBrandingMapper.hasImage(part)
        || !BrandingAssetKeys.belongsToShop(part.getAssetKey(), shopId)
        || !isStoredImageType(part.getContentType())) {
      throw noSuchImage(kind);
    }
    StoredAsset stored = assetStore.get(part.getAssetKey()).orElseThrow(() -> noSuchImage(kind));
    return new StoredAsset(stored.bytes(), part.getContentType());
  }

  private boolean canEditBranding(String shopId, String userId) {
    return shopPermissions.hasManagerAccess(shopId, userId);
  }

  private void requireBrandingEdit(String shopId, String userId) {
    if (!canEditBranding(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, BRANDING_EDIT_DENIED);
    }
  }

  private static BrandingKind requireKind(String kindKey) {
    return BrandingKind.fromKey(kindKey)
        .orElseThrow(
            () ->
                new ResourceNotFoundException(
                    "There is no such invoice image; use logo, signature or watermark"));
  }

  private static ResourceNotFoundException noSuchImage(BrandingKind kind) {
    return new ResourceNotFoundException("No " + kind.key + " has been uploaded");
  }

  private static boolean isStoredImageType(String contentType) {
    return BrandingImageIntake.PNG.equals(contentType) || BrandingImageIntake.JPEG.equals(contentType);
  }

  /** The upload's bytes; the size is checked first so an oversized part is never read into memory. */
  private static byte[] readUpload(MultipartFile file) {
    if (file == null || file.isEmpty()) {
      throw new ValidationException(BrandingImageIntake.EMPTY_MESSAGE);
    }
    if (file.getSize() > BrandingImageIntake.MAX_INPUT_BYTES) {
      throw new ValidationException(BrandingImageIntake.TOO_LARGE_MESSAGE);
    }
    try {
      return file.getBytes();
    } catch (IOException e) {
      throw new ValidationException("The upload could not be read. Please try again.");
    }
  }

  /** Best effort: a leftover object is private and unreferenced, so it must not fail the request. */
  private void deleteAssetQuietly(String key) {
    try {
      assetStore.delete(key);
    } catch (RuntimeException e) {
      log.warn("Could not delete shop asset {}: {}", key, e.getMessage());
    }
  }

  /**
   * Resolved settings for PDF generation (no membership check — caller already scoped by shop).
   */
  public ShopInvoiceSettingsDocument getOrDefaultForShop(String shopId) {
    return resolvedDocument(shopId);
  }

  public InvoiceFieldVisibility fieldsForMode(
      ShopInvoiceSettingsDocument settings, BillingMode billingMode) {
    boolean basic = billingMode == BillingMode.BASIC;
    InvoiceFieldVisibility stored =
        basic ? settings.getBasicFields() : settings.getRegularFields();
    InvoiceFieldVisibility defaults =
        basic ? InvoiceSettingsDefaults.basicFields() : InvoiceSettingsDefaults.regularFields();
    return InvoiceSettingsDefaults.resolve(stored, defaults);
  }

  public void applyVisibility(GenerateInvoiceRequest request, InvoiceFieldVisibility fields) {
    if (request == null || fields == null) {
      return;
    }
    request.setShowSellerDetails(Boolean.TRUE.equals(fields.getShowSellerDetails()));
    request.setShowShopName(Boolean.TRUE.equals(fields.getShowShopName()));
    request.setShowShopAddress(Boolean.TRUE.equals(fields.getShowShopAddress()));
    request.setShowShopTagline(Boolean.TRUE.equals(fields.getShowShopTagline()));
    request.setShowShopPhone(Boolean.TRUE.equals(fields.getShowShopPhone()));
    request.setShowShopEmail(Boolean.TRUE.equals(fields.getShowShopEmail()));
    request.setShowShopGstin(Boolean.TRUE.equals(fields.getShowShopGstin()));
    request.setShowShopPan(Boolean.TRUE.equals(fields.getShowShopPan()));
    request.setShowShopDlNo(Boolean.TRUE.equals(fields.getShowShopDlNo()));
    request.setShowShopFssai(Boolean.TRUE.equals(fields.getShowShopFssai()));
    request.setShowBuyerDetails(Boolean.TRUE.equals(fields.getShowBuyerDetails()));
    request.setShowCustomerName(Boolean.TRUE.equals(fields.getShowCustomerName()));
    request.setShowCustomerAddress(Boolean.TRUE.equals(fields.getShowCustomerAddress()));
    request.setShowCustomerPhone(Boolean.TRUE.equals(fields.getShowCustomerPhone()));
    request.setShowCustomerEmail(Boolean.TRUE.equals(fields.getShowCustomerEmail()));
    request.setShowCustomerGstin(Boolean.TRUE.equals(fields.getShowCustomerGstin()));
    request.setShowCustomerPan(Boolean.TRUE.equals(fields.getShowCustomerPan()));
    request.setShowCustomerDlNo(Boolean.TRUE.equals(fields.getShowCustomerDlNo()));
    request.setShowPaymentMethod(Boolean.TRUE.equals(fields.getShowPaymentMethod()));
    request.setShowCashReceived(Boolean.TRUE.equals(fields.getShowCashReceived()));
    request.setShowTokenNo(Boolean.TRUE.equals(fields.getShowTokenNo()));
    request.setShowTaxDetails(Boolean.TRUE.equals(fields.getShowTaxDetails()));
    request.setShowAmountInWords(Boolean.TRUE.equals(fields.getShowAmountInWords()));
    request.setShowAmountSaved(Boolean.TRUE.equals(fields.getShowAmountSaved()));
    request.setShowAdditionalDiscount(Boolean.TRUE.equals(fields.getShowAdditionalDiscount()));
    request.setShowPack(Boolean.TRUE.equals(fields.getShowPack()));
    request.setShowHsn(Boolean.TRUE.equals(fields.getShowHsn()));
    request.setShowMfg(Boolean.TRUE.equals(fields.getShowMfg()));
    request.setShowExpiry(Boolean.TRUE.equals(fields.getShowExpiry()));
    request.setShowBatch(Boolean.TRUE.equals(fields.getShowBatch()));
    request.setShowMrp(Boolean.TRUE.equals(fields.getShowMrp()));
    request.setShowScheme(Boolean.TRUE.equals(fields.getShowScheme()));
    request.setShowLineDiscount(Boolean.TRUE.equals(fields.getShowLineDiscount()));
    request.setShowSignatures(Boolean.TRUE.equals(fields.getShowSignatures()));
  }

  /** Apply the relevant subset of invoice field visibility to a credit-note print request. */
  public void applyCreditNoteVisibility(
      com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest request,
      InvoiceFieldVisibility fields) {
    if (request == null || fields == null) {
      return;
    }
    request.setShowSellerDetails(Boolean.TRUE.equals(fields.getShowSellerDetails()));
    request.setShowShopName(Boolean.TRUE.equals(fields.getShowShopName()));
    request.setShowShopAddress(Boolean.TRUE.equals(fields.getShowShopAddress()));
    request.setShowShopTagline(Boolean.TRUE.equals(fields.getShowShopTagline()));
    request.setShowShopPhone(Boolean.TRUE.equals(fields.getShowShopPhone()));
    request.setShowShopEmail(Boolean.TRUE.equals(fields.getShowShopEmail()));
    request.setShowShopGstin(Boolean.TRUE.equals(fields.getShowShopGstin()));
    request.setShowShopPan(Boolean.TRUE.equals(fields.getShowShopPan()));
    request.setShowShopDlNo(Boolean.TRUE.equals(fields.getShowShopDlNo()));
    request.setShowShopFssai(Boolean.TRUE.equals(fields.getShowShopFssai()));
    request.setShowBuyerDetails(Boolean.TRUE.equals(fields.getShowBuyerDetails()));
    request.setShowCustomerName(Boolean.TRUE.equals(fields.getShowCustomerName()));
    request.setShowCustomerAddress(Boolean.TRUE.equals(fields.getShowCustomerAddress()));
    request.setShowCustomerPhone(Boolean.TRUE.equals(fields.getShowCustomerPhone()));
    request.setShowCustomerEmail(Boolean.TRUE.equals(fields.getShowCustomerEmail()));
    request.setShowCustomerGstin(Boolean.TRUE.equals(fields.getShowCustomerGstin()));
    request.setShowCustomerPan(Boolean.TRUE.equals(fields.getShowCustomerPan()));
    request.setShowCustomerDlNo(Boolean.TRUE.equals(fields.getShowCustomerDlNo()));
    request.setShowPaymentMethod(Boolean.TRUE.equals(fields.getShowPaymentMethod()));
    request.setShowTaxDetails(Boolean.TRUE.equals(fields.getShowTaxDetails()));
    request.setShowAmountInWords(Boolean.TRUE.equals(fields.getShowAmountInWords()));
    request.setShowPack(Boolean.TRUE.equals(fields.getShowPack()));
    request.setShowHsn(Boolean.TRUE.equals(fields.getShowHsn()));
    request.setShowMfg(Boolean.TRUE.equals(fields.getShowMfg()));
    request.setShowBatch(Boolean.TRUE.equals(fields.getShowBatch()));
    request.setShowExpiry(Boolean.TRUE.equals(fields.getShowExpiry()));
    request.setShowSignatures(Boolean.TRUE.equals(fields.getShowSignatures()));
  }

  public String previewHtml(
      String shopId, String userId, PreviewInvoiceSettingsRequest request) {
    shopValidator.validateShopAccess(membershipService.hasAccess(userId, shopId));
    Shop shop =
        shopRepository
            .findById(shopId)
            .orElseThrow(() -> new ResourceNotFoundException("Shop", "shopId", shopId));

    BillingMode mode = parseBillingMode(
        request != null ? request.getPreviewBillingMode() : null);
    String printerType = resolvePreviewPrinter(request);

    ShopInvoiceSettingsDocument draft = draftFromPreview(shopId, request);
    // Estimate tab (BASIC) always uses the estimate template field set + estimate chrome
    boolean estimatePreview = mode == BillingMode.BASIC;
    InvoiceFieldVisibility fields =
        estimatePreview
            ? fieldsForMode(draft, BillingMode.BASIC)
            : fieldsForMode(draft, mode);

    GenerateInvoiceRequest invoice = buildSampleInvoice(shop, mode, estimatePreview);
    applyVisibility(invoice, fields);
    if (estimatePreview) {
      invoice.setDocumentType("ESTIMATE");
      invoice.setShowTaxDetails(false);
    }
    invoice.setFooterNote(draft.getFooterNote() != null ? draft.getFooterNote() : "");
    invoice.setPrinterType(printerType);
    // the images as the draft shows them, so a position or size is seen before it is saved
    invoice.setBranding(shopBrandingService.forPrint(draft, printerType));

    return documentService.generateInvoiceHtml(invoice);
  }

  ShopInvoiceSettingsDocument draftFromPreview(
      String shopId, PreviewInvoiceSettingsRequest request) {
    ShopInvoiceSettingsDocument base = resolvedDocument(shopId);
    if (request == null) {
      return base;
    }
    if (StringUtils.hasText(request.getDefaultPrinterType())) {
      base.setDefaultPrinterType(PrinterType.from(request.getDefaultPrinterType()).name());
    }
    if (request.getFooterNote() != null) {
      base.setFooterNote(request.getFooterNote());
    }
    if (request.getRegularFields() != null) {
      base.setRegularFields(
          InvoiceSettingsDefaults.resolve(
              request.getRegularFields(), InvoiceSettingsDefaults.regularFields()));
    }
    if (request.getBasicFields() != null) {
      base.setBasicFields(
          InvoiceSettingsDefaults.resolve(
              request.getBasicFields(), InvoiceSettingsDefaults.basicFields()));
    }
    if (request.getBranding() != null) {
      // carried on the draft only (never saved); rendering reads them from here
      base.setBranding(
          InvoiceBrandingMapper.applyChoices(base.getBranding(), request.getBranding()));
    }
    return base;
  }

  private String resolvePreviewPrinter(PreviewInvoiceSettingsRequest request) {
    if (request == null) {
      return InvoiceSettingsDefaults.DEFAULT_PRINTER_TYPE;
    }
    if (StringUtils.hasText(request.getPreviewPrinterType())) {
      return PrinterType.from(request.getPreviewPrinterType()).name();
    }
    if (StringUtils.hasText(request.getDefaultPrinterType())) {
      return PrinterType.from(request.getDefaultPrinterType()).name();
    }
    return InvoiceSettingsDefaults.DEFAULT_PRINTER_TYPE;
  }

  private ShopInvoiceSettingsDocument resolvedDocument(String shopId) {
    return settingsRepository
        .findByShopId(shopId)
        .map(this::hydrateResolved)
        .orElseGet(() -> InvoiceSettingsDefaults.unsavedDefaults(shopId));
  }

  private ShopInvoiceSettingsDocument hydrateResolved(ShopInvoiceSettingsDocument doc) {
    if (!StringUtils.hasText(doc.getDefaultPrinterType())) {
      doc.setDefaultPrinterType(InvoiceSettingsDefaults.DEFAULT_PRINTER_TYPE);
    } else {
      doc.setDefaultPrinterType(PrinterType.from(doc.getDefaultPrinterType()).name());
    }
    if (doc.getFooterNote() == null) {
      doc.setFooterNote("");
    }
    doc.setRegularFields(
        InvoiceSettingsDefaults.resolve(
            doc.getRegularFields(), InvoiceSettingsDefaults.regularFields()));
    doc.setBasicFields(
        InvoiceSettingsDefaults.resolve(
            doc.getBasicFields(), InvoiceSettingsDefaults.basicFields()));
    // branding stays as stored (null = none); only its choices are brought to allowed values
    InvoiceBrandingMapper.resolveChoices(doc.getBranding());
    return doc;
  }

  private InvoiceSettingsResponse toResponse(
      ShopInvoiceSettingsDocument doc, boolean canEditBranding) {
    ShopInvoiceSettingsDocument resolved = hydrateResolved(copyDoc(doc));
    return new InvoiceSettingsResponse(
        resolved.getShopId(),
        resolved.getDefaultPrinterType(),
        resolved.getFooterNote(),
        resolved.getRegularFields(),
        resolved.getBasicFields(),
        InvoiceBrandingMapper.toResponse(resolved.getBranding(), canEditBranding));
  }

  static ShopInvoiceSettingsDocument copyDoc(ShopInvoiceSettingsDocument src) {
    ShopInvoiceSettingsDocument copy = new ShopInvoiceSettingsDocument();
    copy.setId(src.getId());
    copy.setShopId(src.getShopId());
    copy.setDefaultPrinterType(src.getDefaultPrinterType());
    copy.setFooterNote(src.getFooterNote());
    copy.setRegularFields(InvoiceSettingsDefaults.copy(src.getRegularFields()));
    copy.setBasicFields(InvoiceSettingsDefaults.copy(src.getBasicFields()));
    copy.setBranding(InvoiceBranding.copy(src.getBranding()));
    copy.setUpdatedAt(src.getUpdatedAt());
    copy.setUpdatedByUserId(src.getUpdatedByUserId());
    return copy;
  }

  private static BillingMode parseBillingMode(String value) {
    if (value != null && value.trim().equalsIgnoreCase(BillingMode.BASIC.name())) {
      return BillingMode.BASIC;
    }
    return BillingMode.REGULAR;
  }

  GenerateInvoiceRequest buildSampleInvoice(Shop shop, BillingMode billingMode) {
    return buildSampleInvoice(shop, billingMode, billingMode == BillingMode.BASIC);
  }

  GenerateInvoiceRequest buildSampleInvoice(
      Shop shop, BillingMode billingMode, boolean estimateChrome) {
    GenerateInvoiceRequest request = new GenerateInvoiceRequest();
    boolean basic = billingMode == BillingMode.BASIC;
    request.setBillingMode(billingMode.name());
    request.setDocumentType(estimateChrome ? "ESTIMATE" : "SALE");
    if (estimateChrome) {
      request.setInvoiceNo("EST-00001");
    } else {
      request.setInvoiceNo(basic ? "BSC-00001" : "INV-00001");
    }

    if ("cafe".equalsIgnoreCase(shop.getVerticalId())) {
      request.setTokenNo("12");
    }

    LocalDateTime now = LocalDateTime.now(IST);
    request.setInvoiceDate(now.format(DateTimeFormatter.ofPattern("dd-MM-yyyy")));
    request.setInvoiceTime(now.format(DateTimeFormatter.ofPattern("hh:mm a")));
    request.setSoldAt(Instant.now());

    request.setShopName(shop.getName() != null ? shop.getName() : "Sample Shop");
    request.setShopAddress(formatShopAddress(shop));
    request.setShopDlNo(shop.getDlNo());
    request.setShopFssai(shop.getFssai());
    request.setShopGstin(shop.getGstinNo());
    request.setShopPhone(shop.getContactPhone());
    request.setShopEmail(shop.getContactEmail());
    request.setShopTagline(shop.getTagline());
    String shopPan = shop.getPanNo();
    if ((shopPan == null || shopPan.isEmpty())
        && shop.getGstinNo() != null
        && shop.getGstinNo().length() >= 12) {
      shopPan = shop.getGstinNo().substring(2, 12);
    }
    request.setShopPan(shopPan);
    if (shop.getLocation() != null && StringUtils.hasText(shop.getLocation().getState())) {
      request.setPlaceOfSupply(shop.getLocation().getState());
    }

    request.setCustomerName("Sample Customer");
    request.setCustomerAddress("12 Sample Street, Sample City");
    request.setCustomerDlNo("DL-SAMPLE-001");
    request.setCustomerGstin("29AABCU9603R1ZM");
    request.setCustomerPan("AABCU9603R");
    request.setCustomerPhone("9876543210");
    request.setCustomerEmail("customer@example.com");

    List<InvoiceItem> items = new ArrayList<>();
    items.add(
        sampleItem(
            "Sample Medicine A",
            "30049099",
            "Acme Pharma",
            "12/27",
            "BATCH-A1",
            bd("120.00"),
            bd("100.00"),
            bd("2.00"),
            bd("200.00"),
            2,
            10,
            1,
            "2.5",
            "2.5"));
    items.add(
        sampleItem(
            "Sample Medicine B",
            "30041010",
            "Beta Labs",
            "06/28",
            "BATCH-B2",
            bd("80.00"),
            bd("70.00"),
            bd("0.00"),
            bd("70.00"),
            1,
            null,
            null,
            "2.5",
            "2.5"));
    request.setItems(items);

    BigDecimal subTotal = bd("270.00");
    BigDecimal additionalDiscount = bd("5.00");
    BigDecimal sgst = bd("6.63");
    BigDecimal cgst = bd("6.63");
    BigDecimal taxTotal = sgst.add(cgst);
    BigDecimal grandTotal = subTotal.subtract(additionalDiscount).add(taxTotal);
    BigDecimal totalMrp = bd("320.00");

    request.setSubTotal(subTotal);
    request.setDiscountTotal(BigDecimal.ZERO);
    request.setSaleAdditionalDiscountTotal(additionalDiscount);
    request.setSgstAmount(sgst);
    request.setCgstAmount(cgst);
    request.setSgstPercent(bd("2.5"));
    request.setCgstPercent(bd("2.5"));
    request.setTaxTotal(taxTotal);
    request.setRoundOff(BigDecimal.ZERO);
    request.setGrandTotal(grandTotal);
    request.setTotalMRPAmount(totalMrp);
    request.setTotalAmountSaved(totalMrp.subtract(grandTotal));
    request.setPaymentMethod("CASH");
    // Sample figures so the Customer Paid / Amount Refund switch has something to show or hide.
    if (!estimateChrome) {
      request.setCashAmount(grandTotal);
      request.setCashReceived(bd("500.00"));
      request.setChangeReturned(bd("500.00").subtract(grandTotal));
    }
    request.setAmountInWords(AmountToWordsConverter.convertAmountToWords(grandTotal));
    request.setFooterNote("");

    return request;
  }

  private static InvoiceItem sampleItem(
      String name,
      String hsn,
      String company,
      String expiry,
      String batch,
      BigDecimal mrp,
      BigDecimal rate,
      BigDecimal lineDiscount,
      BigDecimal total,
      int qty,
      Integer schemePayFor,
      Integer schemeFree,
      String cgst,
      String sgst) {
    InvoiceItem item = new InvoiceItem();
    item.setName(name);
    item.setHsn(hsn);
    item.setCompanyName(company);
    item.setExpiryDate(expiry);
    item.setBatchNo(batch);
    item.setMaximumRetailPrice(mrp);
    item.setPriceToRetail(rate);
    item.setSaleAdditionalDiscount(lineDiscount);
    item.setTotalAmount(total);
    item.setQuantity(BigDecimal.valueOf(qty));
    item.setSchemePayFor(schemePayFor);
    item.setSchemeFree(schemeFree);
    if (schemeFree != null) {
      item.setScheme(schemeFree);
    }
    item.setCgst(cgst);
    item.setSgst(sgst);
    item.setGstPercent(bd(cgst).add(bd(sgst)));
    return item;
  }

  private static String formatShopAddress(Shop shop) {
    if (shop.getLocation() == null) {
      return "";
    }
    List<String> parts = new ArrayList<>();
    if (StringUtils.hasText(shop.getLocation().getPrimaryAddress())) {
      parts.add(shop.getLocation().getPrimaryAddress());
    }
    if (StringUtils.hasText(shop.getLocation().getSecondaryAddress())) {
      parts.add(shop.getLocation().getSecondaryAddress());
    }
    if (StringUtils.hasText(shop.getLocation().getCity())) {
      parts.add(shop.getLocation().getCity());
    }
    if (StringUtils.hasText(shop.getLocation().getState())) {
      parts.add(shop.getLocation().getState());
    }
    if (StringUtils.hasText(shop.getLocation().getPin())) {
      parts.add(shop.getLocation().getPin());
    }
    return String.join(", ", parts);
  }

  private static BigDecimal bd(String value) {
    return new BigDecimal(value).setScale(2, RoundingMode.HALF_UP);
  }
}
