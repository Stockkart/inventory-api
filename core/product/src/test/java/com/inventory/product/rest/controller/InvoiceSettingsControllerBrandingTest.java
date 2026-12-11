package com.inventory.product.rest.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.heavy.HeavyRequest;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.rest.dto.response.InvoiceSettingsResponse;
import com.inventory.product.service.InvoiceSettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.multipart.MultipartFile;

/** The branding endpoints: where the shop and user come from, and the headers on the image. */
@ExtendWith(MockitoExtension.class)
class InvoiceSettingsControllerBrandingTest {

  @Mock private InvoiceSettingsService invoiceSettingsService;
  @InjectMocks private InvoiceSettingsController controller;

  private MockHttpServletRequest request;

  @BeforeEach
  void setUp() {
    request = new MockHttpServletRequest();
    request.setAttribute("userId", "user-1");
    request.setAttribute("shopId", "shop-1");
    // what a client might send to reach another shop: never read
    request.addHeader("X-Shop-Id", "shop-2");
    request.setParameter("shopId", "shop-2");
  }

  @Test
  void theImageIsServedWithItsTypeAndIsNeitherCachedNorSniffed() {
    byte[] bytes = {(byte) 0x89, 'P', 'N', 'G'};
    when(invoiceSettingsService.getBrandingImage("shop-1", "user-1", "logo"))
        .thenReturn(new StoredAsset(bytes, "image/png"));

    ResponseEntity<byte[]> response = controller.getBrandingImage("logo", request);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getBody()).isEqualTo(bytes);
    assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
    assertThat(response.getHeaders().getCacheControl()).isEqualTo("private, no-store");
    assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
  }

  @Test
  void uploadAndDeletePassTheSignedInShopAndUserAndReturnTheSettings() {
    MockMultipartFile file = new MockMultipartFile("file", "logo.png", "image/png", new byte[] {1});
    InvoiceSettingsResponse settings = new InvoiceSettingsResponse();
    when(invoiceSettingsService.uploadBrandingImage("shop-1", "user-1", "signature", file))
        .thenReturn(settings);
    when(invoiceSettingsService.deleteBrandingImage("shop-1", "user-1", "signature"))
        .thenReturn(settings);

    ResponseEntity<ApiResponse<InvoiceSettingsResponse>> uploaded =
        controller.uploadBrandingImage("signature", file, request);
    ResponseEntity<ApiResponse<InvoiceSettingsResponse>> deleted =
        controller.deleteBrandingImage("signature", request);

    assertThat(uploaded.getBody().getData()).isSameAs(settings);
    assertThat(deleted.getBody().getData()).isSameAs(settings);
    verify(invoiceSettingsService).uploadBrandingImage("shop-1", "user-1", "signature", file);
    verify(invoiceSettingsService).deleteBrandingImage("shop-1", "user-1", "signature");
  }

  @Test
  void withoutASignedInUserOrShopNothingIsDone() {
    MockHttpServletRequest anonymous = new MockHttpServletRequest();
    MockHttpServletRequest noShop = new MockHttpServletRequest();
    noShop.setAttribute("userId", "user-1");

    for (MockHttpServletRequest bad : new MockHttpServletRequest[] {anonymous, noShop}) {
      assertThatThrownBy(() -> controller.getBrandingImage("logo", bad))
          .isInstanceOf(AuthenticationException.class);
      assertThatThrownBy(() -> controller.deleteBrandingImage("logo", bad))
          .isInstanceOf(AuthenticationException.class);
      assertThatThrownBy(() -> controller.uploadBrandingImage("logo", null, bad))
          .isInstanceOf(AuthenticationException.class);
    }
    verifyNoInteractions(invoiceSettingsService);
  }

  @Test
  void theUploadIsAMultipartPutWithPartFileAndTakesAnImportSlot() throws Exception {
    java.lang.reflect.Method upload =
        InvoiceSettingsController.class.getMethod(
            "uploadBrandingImage", String.class, MultipartFile.class, jakarta.servlet.http.HttpServletRequest.class);

    PutMapping mapping = upload.getAnnotation(PutMapping.class);
    assertThat(mapping.value()).containsExactly("/branding/{kind}");
    assertThat(mapping.consumes()).containsExactly(MediaType.MULTIPART_FORM_DATA_VALUE);
    assertThat(upload.getAnnotation(HeavyRequest.class).value()).isEqualTo(HeavyKind.IMPORT);
    assertThat(
            upload.getParameters()[1]
                .getAnnotation(org.springframework.web.bind.annotation.RequestParam.class)
                .value())
        .isEqualTo("file");
  }
}
