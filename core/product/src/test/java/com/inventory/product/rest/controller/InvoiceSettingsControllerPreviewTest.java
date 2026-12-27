package com.inventory.product.rest.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.product.service.InvoiceSettingsService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/** The invoice preview: an HTML page shown in a frame that runs no scripts. */
@ExtendWith(MockitoExtension.class)
class InvoiceSettingsControllerPreviewTest {

  @Mock private InvoiceSettingsService invoiceSettingsService;
  @InjectMocks private InvoiceSettingsController controller;

  @Test
  void theProxyMustNotRewriteThePage() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute("userId", "user-1");
    request.setAttribute("shopId", "shop-1");
    when(invoiceSettingsService.previewHtml("shop-1", "user-1", null)).thenReturn("<p>a@b.in</p>");

    ResponseEntity<String> response = controller.preview(null, request);

    // Without no-transform, Cloudflare swaps addresses for "[email protected]".
    assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store, no-transform");
    assertThat(response.getBody()).isEqualTo("<p>a@b.in</p>");
  }
}
