package com.inventory.product.domain.model;

import com.inventory.product.domain.model.enums.DocumentType;
import com.inventory.product.domain.model.enums.EstimateState;

/** Null-safe helpers for {@link Purchase#getDocumentType()} (legacy rows default to SALE). */
public final class DocumentTypes {

  private DocumentTypes() {}

  public static DocumentType resolve(Purchase purchase) {
    if (purchase == null || purchase.getDocumentType() == null) {
      return DocumentType.SALE;
    }
    return purchase.getDocumentType();
  }

  public static boolean isEstimate(Purchase purchase) {
    return resolve(purchase) == DocumentType.ESTIMATE;
  }

  public static boolean isOpenEstimate(Purchase purchase) {
    return isEstimate(purchase) && purchase.getEstimateState() == EstimateState.OPEN;
  }

  /**
   * Whether this user may work with the bill: its owner, or anyone in the shop when it is a QR table
   * bill. The caller has already checked the shop.
   */
  public static boolean isOpenToUser(Purchase purchase, String userId) {
    return purchase.getCafeTableGroupId() != null
        || (userId != null && userId.equals(purchase.getUserId()));
  }

  public static boolean isSaleDocument(Purchase purchase) {
    return resolve(purchase) == DocumentType.SALE;
  }
}
