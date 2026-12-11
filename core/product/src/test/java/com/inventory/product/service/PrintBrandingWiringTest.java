package com.inventory.product.service;

import static com.inventory.product.branding.BrandingTestFixtures.flat;
import static com.inventory.product.branding.BrandingTestFixtures.png;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.documentservice.api.DotMatrixDocument;
import com.inventory.documentservice.api.DotMatrixDocumentKind;
import com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest;
import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.service.DocumentService;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.product.assets.InMemoryShopAssetStore;
import com.inventory.product.branding.ShopBrandingService;
import com.inventory.product.domain.model.InvoiceBranding;
import com.inventory.product.domain.model.InvoiceSettingsDefaults;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.service.creditnote.CreditNoteDocumentAssembler;
import com.inventory.product.service.creditnote.CreditNotePartyRole;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * A real bill, estimate and credit note carry the shop's images to the printer that shows them:
 * A4 all three, thermal the logo, dot matrix nothing (and the store is not even asked).
 */
class PrintBrandingWiringTest {

  private static final String SHOP = "shop-1";
  private static final String LOGO_KEY = "shops/shop-1/invoice/logo-1.png";
  private static final String SIGNATURE_KEY = "shops/shop-1/invoice/signature-1.png";
  private static final String WATERMARK_KEY = "shops/shop-1/invoice/watermark-1.png";

  private final PurchaseRepository purchaseRepository = mock(PurchaseRepository.class);
  private final ShopRepository shopRepository = mock(ShopRepository.class);
  private final InvoiceSettingsService settingsService = mock(InvoiceSettingsService.class);
  private final DocumentService documentService = mock(DocumentService.class);
  private InMemoryShopAssetStore store;
  private InvoiceService invoices;
  private CreditNoteService creditNotes;
  private ShopInvoiceSettingsDocument settings;

  @BeforeEach
  void setUp() {
    store = spy(new InMemoryShopAssetStore());
    store.put(LOGO_KEY, png(flat(600, 300, false, 0x1050A0)), "image/png");
    store.put(SIGNATURE_KEY, png(flat(500, 200, true, 0)), "image/png");
    store.put(WATERMARK_KEY, png(flat(400, 400, false, 0x206020)), "image/png");
    clearInvocations(store);
    ShopBrandingService branding = new ShopBrandingService(store, null);

    settings = InvoiceSettingsDefaults.unsavedDefaults(SHOP);
    InvoiceBranding stored = new InvoiceBranding();
    InvoiceBranding.Logo logo = new InvoiceBranding.Logo();
    fill(logo, LOGO_KEY, 600, 300);
    InvoiceBranding.Signature signature = new InvoiceBranding.Signature();
    fill(signature, SIGNATURE_KEY, 500, 200);
    InvoiceBranding.Watermark watermark = new InvoiceBranding.Watermark();
    fill(watermark, WATERMARK_KEY, 400, 400);
    stored.setLogo(logo);
    stored.setSignature(signature);
    stored.setWatermark(watermark);
    settings.setBranding(stored);

    Shop shop = new Shop();
    shop.setName("City Care Pharmacy");
    when(shopRepository.findById(SHOP)).thenReturn(Optional.of(shop));
    when(settingsService.getOrDefaultForShop(SHOP)).thenReturn(settings);
    when(settingsService.fieldsForMode(any(), any())).thenReturn(InvoiceSettingsDefaults.regularFields());
    when(documentService.generateInvoice(any())).thenReturn(new byte[] {1});
    when(documentService.generateCreditNote(any())).thenReturn(new byte[] {1});
    when(documentService.renderInvoiceForPrint(any()))
        .thenReturn(new DotMatrixDocument("text", DotMatrixDocumentKind.values()[0], "INV-1"));

    Purchase purchase = new Purchase();
    purchase.setId("p-1");
    purchase.setShopId(SHOP);
    purchase.setInvoiceNo("INV-1");
    when(purchaseRepository.findById("p-1")).thenReturn(Optional.of(purchase));

    invoices = new InvoiceService();
    ReflectionTestUtils.setField(invoices, "purchaseRepository", purchaseRepository);
    ReflectionTestUtils.setField(invoices, "shopRepository", shopRepository);
    ReflectionTestUtils.setField(invoices, "documentService", documentService);
    ReflectionTestUtils.setField(invoices, "invoiceSettingsService", settingsService);
    ReflectionTestUtils.setField(invoices, "shopBrandingService", branding);

    CreditNoteDocumentAssembler assembler =
        new CreditNoteDocumentAssembler() {
          @Override
          public CreditNotePartyRole partyRole() {
            return CreditNotePartyRole.CUSTOMER;
          }

          @Override
          public GenerateCreditNoteRequest assemble(
              String documentId, String shopId, Shop shop, ShopInvoiceSettingsDocument settings) {
            return new GenerateCreditNoteRequest();
          }
        };
    creditNotes =
        new CreditNoteService(
            shopRepository, settingsService, documentService, branding, List.of(assembler), mock(MetricsWrapper.class));
  }

  private static void fill(InvoiceBranding.Part part, String key, int width, int height) {
    part.setAssetKey(key);
    part.setContentType("image/png");
    part.setWidth(width);
    part.setHeight(height);
    part.setEnabled(true);
  }

  private InvoiceBrandingView invoiceBranding() {
    ArgumentCaptor<GenerateInvoiceRequest> sent = ArgumentCaptor.forClass(GenerateInvoiceRequest.class);
    verify(documentService).generateInvoice(sent.capture());
    return sent.getValue().getBranding();
  }

  private InvoiceBrandingView noteBranding() {
    ArgumentCaptor<GenerateCreditNoteRequest> sent = ArgumentCaptor.forClass(GenerateCreditNoteRequest.class);
    verify(documentService).generateCreditNote(sent.capture());
    return sent.getValue().getBranding();
  }

  @Test
  void anA4BillCarriesLogoSignatureAndWatermark() {
    invoices.generateInvoicePdf("p-1", SHOP, "NORMAL");

    InvoiceBrandingView view = invoiceBranding();
    assertThat(view.logo()).isNotNull();
    assertThat(view.logoPosition()).isEqualTo("LEFT");
    assertThat(view.signature()).isNotNull();
    assertThat(view.watermark()).isNotNull();
  }

  @Test
  void aBillOnTheShopsDefaultPrinterUsesThatPrinter() {
    settings.setDefaultPrinterType("THERMAL_3INCH");

    invoices.generateInvoicePdf("p-1", SHOP, null);

    InvoiceBrandingView view = invoiceBranding();
    assertThat(view.logo()).isNotNull();
    assertThat(view.signature()).isNull();
    assertThat(view.watermark()).isNull();
  }

  @Test
  void aDotMatrixBillCarriesNothingAndTheStoreIsNotAsked() {
    invoices.generateInvoicePdf("p-1", SHOP, "DOT_MATRIX");
    assertThat(invoiceBranding()).isNull();

    invoices.renderInvoiceForPrint("p-1", SHOP);
    ArgumentCaptor<GenerateInvoiceRequest> sent = ArgumentCaptor.forClass(GenerateInvoiceRequest.class);
    verify(documentService).renderInvoiceForPrint(sent.capture());
    assertThat(sent.getValue().getBranding()).isNull();
    verifyNoInteractions(store);
  }

  @Test
  void anA4CreditNoteCarriesAllThreeAndAThermalOneTheLogo() {
    creditNotes.generateCustomerCreditNotePdf("r-1", SHOP, "NORMAL");
    InvoiceBrandingView a4 = noteBranding();
    assertThat(a4.logo()).isNotNull();
    assertThat(a4.signature()).isNotNull();
    assertThat(a4.watermark()).isNotNull();

    clearInvocations(documentService);
    creditNotes.generateCustomerCreditNotePdf("r-1", SHOP, "THERMAL_3INCH");
    InvoiceBrandingView thermal = noteBranding();
    assertThat(thermal.logo()).isNotNull();
    assertThat(thermal.signature()).isNull();
    assertThat(thermal.watermark()).isNull();
  }

  @Test
  void aDotMatrixCreditNoteCarriesNothing() {
    creditNotes.generateCustomerCreditNotePdf("r-1", SHOP, "DOT_MATRIX");

    assertThat(noteBranding()).isNull();
    verifyNoInteractions(store);
  }

  @Test
  void aShopWithoutImagesPrintsAsBefore() {
    settings.setBranding(null);

    invoices.generateInvoicePdf("p-1", SHOP, "NORMAL");
    creditNotes.generateCustomerCreditNotePdf("r-1", SHOP, "NORMAL");

    assertThat(invoiceBranding()).isNull();
    assertThat(noteBranding()).isNull();
    verify(store, org.mockito.Mockito.never()).get(anyString());
  }
}
