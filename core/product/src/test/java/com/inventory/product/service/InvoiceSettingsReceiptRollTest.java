package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.inventory.documentservice.api.PrinterType;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.domain.repository.ShopInvoiceSettingsRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InvoiceSettingsReceiptRollTest {

  @Mock private ShopInvoiceSettingsRepository settingsRepository;
  @InjectMocks private InvoiceSettingsService service;

  @ParameterizedTest
  @CsvSource({
    "THERMAL_2INCH, THERMAL_2INCH",
    "THERMAL_3INCH, THERMAL_3INCH",
    "NORMAL, THERMAL_3INCH",
    "DOT_MATRIX, THERMAL_3INCH"
  })
  void onlyATwoInchDefaultMovesTicketsOffTheThreeInchRoll(String stored, PrinterType roll) {
    ShopInvoiceSettingsDocument settings = new ShopInvoiceSettingsDocument();
    settings.setDefaultPrinterType(stored);
    when(settingsRepository.findByShopId("shop-1")).thenReturn(Optional.of(settings));

    assertThat(service.receiptRoll("shop-1")).isEqualTo(roll);
  }

  @Test
  void aShopThatNeverSavedSettingsPrintsOnThreeInch() {
    when(settingsRepository.findByShopId("shop-1")).thenReturn(Optional.empty());

    assertThat(service.receiptRoll("shop-1")).isEqualTo(PrinterType.THERMAL_3INCH);
  }
}
