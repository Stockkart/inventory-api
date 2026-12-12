package com.inventory.product.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.ShopInvoiceSettingsRepository;
import com.inventory.product.rest.dto.response.GettingStartedResponse;
import com.inventory.user.api.ShopPermissions;
import com.inventory.user.api.ShopTeam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Answers the owner's "Get started" card (guided-tour R5.2): has the shop a product, a sale, saved
 * invoice settings and staff. Each answer is an existence check (limit 1), never a count.
 *
 * <p>Owner only: the caller must own the shop the session resolved, checked through {@link
 * ShopPermissions#hasOwnerAccess} before anything is read. The web asks only while the card is
 * open, so a shop that finished or dismissed it never reaches this.
 */
@Service
public class GettingStartedService {

  @Autowired private ShopPermissions shopPermissions;

  @Autowired private ShopTeam shopTeam;

  @Autowired private ProductRepository productRepository;

  @Autowired private PurchaseRepository purchaseRepository;

  @Autowired private ShopInvoiceSettingsRepository invoiceSettingsRepository;

  /**
   * @param shopId the session's shop, never a value the caller sent in the request body or path
   * @param userId the session's user
   */
  public GettingStartedResponse status(String shopId, String userId) {
    if (!StringUtils.hasText(shopId) || !StringUtils.hasText(userId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Unauthorized access to shop");
    }
    if (!shopPermissions.hasOwnerAccess(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, "Only the shop owner can see the get started list");
    }
    return new GettingStartedResponse(
        productRepository.existsByShopId(shopId),
        purchaseRepository.existsByShopIdAndStatus(shopId, PurchaseStatus.COMPLETED),
        invoiceSettingsRepository.existsByShopId(shopId),
        shopTeam.hasStaff(shopId, userId));
  }
}
