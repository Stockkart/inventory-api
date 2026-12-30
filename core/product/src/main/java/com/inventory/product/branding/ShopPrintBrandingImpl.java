package com.inventory.product.branding;

import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.api.PrinterType;
import com.inventory.documentservice.api.port.ShopPrintBranding;
import com.inventory.product.domain.model.InvoiceBranding;
import com.inventory.product.domain.model.ShopInvoiceSettingsDocument;
import com.inventory.product.domain.repository.ShopInvoiceSettingsRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The bill's A4 logo and signature for payslips (payslip-template T2): the shop's saved invoice
 * settings through {@link ShopBrandingService#forPrint}, so payslips share the bills' image cache
 * and their pause after a store failure. Any failure means no pictures, never a failed payslip.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShopPrintBrandingImpl implements ShopPrintBranding {

  private final ShopInvoiceSettingsRepository settingsRepository;
  private final ShopBrandingService brandingService;

  @Override
  public InvoiceBrandingView a4(String shopId) {
    try {
      ShopInvoiceSettingsDocument settings = settingsRepository.findByShopId(shopId).orElse(null);
      return settings != null
          ? brandingService.forPrint(settings, PrinterType.NORMAL.name()) : null;
    } catch (RuntimeException e) {
      log.warn("Shop pictures for a payslip not loaded for shop {}: {}", shopId,
          e.getClass().getSimpleName());
      return null;
    }
  }

  @Override
  public Pictures pictures(String shopId) {
    try {
      InvoiceBranding branding = settingsRepository.findByShopId(shopId)
          .map(ShopInvoiceSettingsDocument::getBranding).orElse(null);
      if (branding == null) {
        return new Pictures(false, false);
      }
      return new Pictures(ShopBrandingService.prints(branding.getLogo(), shopId),
          ShopBrandingService.prints(branding.getSignature(), shopId));
    } catch (RuntimeException e) {
      log.warn("Shop pictures for the payslip settings not read for shop {}: {}", shopId,
          e.getClass().getSimpleName());
      return new Pictures(false, false);
    }
  }
}
