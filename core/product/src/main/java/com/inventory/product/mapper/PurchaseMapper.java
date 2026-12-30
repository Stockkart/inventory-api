package com.inventory.product.mapper;

import com.inventory.common.util.GstMath;
import com.inventory.product.domain.model.Inventory;
import com.inventory.product.domain.model.enums.BillingMode;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.model.enums.SchemeType;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.AddToCartRequest;
import com.inventory.product.rest.dto.request.CheckoutRequest;
import com.inventory.product.rest.dto.response.AddToCartResponse;
import com.inventory.product.rest.dto.response.CheckoutResponse;
import com.inventory.product.rest.dto.response.PurchaseListResponse;
import com.inventory.product.rest.dto.response.PurchaseSummaryDto;
import com.inventory.product.rest.dto.response.SaleStatusResponse;
import com.inventory.product.util.PurchaseItemRefs;
import com.inventory.product.utils.CheckoutUtils;
import com.inventory.product.utils.SaleTaxBreakdown;
import com.inventory.product.service.SaleChargeChoices;
import com.inventory.product.service.PurchaseCustomerRequests;
import com.inventory.user.domain.model.Customer;
import com.inventory.user.service.CustomerService;
import org.mapstruct.AfterMapping;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.ReportingPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Mapper(componentModel = "spring", imports = {Instant.class, BigDecimal.class, PurchaseStatus.class}, unmappedTargetPolicy = ReportingPolicy.IGNORE)
public abstract class PurchaseMapper {
  
  @Autowired
  protected CustomerService customerService;
  
  @Autowired
  protected InventoryRepository inventoryRepository;

  @Autowired
  protected ShopRepository shopRepository;


  @Mapping(target = "saleId", source = "id")
  @Mapping(target = "valid", source = "valid")
  public abstract SaleStatusResponse toStatusResponse(Purchase purchase);

  // New mapping methods for creating Purchase and PurchaseItem

  // MongoDB will auto-generate the id as ObjectId
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "soldAt", expression = "java(Instant.now())")
  @Mapping(target = "valid", constant = "true")
  @Mapping(target = "items", source = "purchaseItems")
  @Mapping(target = "subTotal", source = "subTotal")
  @Mapping(target = "taxTotal", source = "taxTotal")
  @Mapping(target = "discountTotal", source = "discountTotal")
  @Mapping(target = "grandTotal", source = "grandTotal")
  @Mapping(target = "paymentMethod", source = "request.paymentMethod")
  @Mapping(target = "businessType", ignore = true)
  @Mapping(target = "invoiceNo", ignore = true)
  @Mapping(target = "shopId", ignore = true)
  @Mapping(target = "userId", ignore = true)
  @Mapping(target = "status", ignore = true)
  public abstract Purchase toPurchase(CheckoutRequest request, List<PurchaseItem> purchaseItems,
                      BigDecimal subTotal, BigDecimal taxTotal,
                      BigDecimal discountTotal, BigDecimal grandTotal);

  @Mapping(target = "sellableRef", ignore = true)
  @Mapping(target = "stockRef", ignore = true)
  @Mapping(target = "name", source = "inventory.name")
  @Mapping(target = "quantity", expression = "java(item.getQuantity() != null ? java.math.BigDecimal.valueOf(item.getQuantity()) : java.math.BigDecimal.ZERO)")
  @Mapping(target = "maximumRetailPrice", source = "inventory.maximumRetailPrice")
  @Mapping(target = "priceToRetail", source = "item.priceToRetail")
  @Mapping(target = "discount", expression = "java(calculateDiscount(inventory.getMaximumRetailPrice(), item.getPriceToRetail()))")
  @Mapping(target = "saleAdditionalDiscount", source = "inventory.saleAdditionalDiscount")
  @Mapping(target = "totalAmount", expression = "java(calculateTotalAmount(item.getPriceToRetail(), inventory.getSaleAdditionalDiscount(), item.getQuantity() != null ? java.math.BigDecimal.valueOf(item.getQuantity()) : java.math.BigDecimal.ZERO, inventory.getCgst(), inventory.getSgst()))")
  @Mapping(target = "sgst", source = "inventory.sgst")
  @Mapping(target = "cgst", source = "inventory.cgst")
  @Mapping(target = "costPrice", source = "inventory.costPrice")
  public abstract PurchaseItem toPurchaseItem(CheckoutRequest.CheckoutItem item, Inventory inventory);

  @AfterMapping
  protected void completeCheckoutLine(@MappingTarget PurchaseItem purchaseItem, Inventory inventory) {
    enrichPurchaseItemMargin(purchaseItem);
    PurchaseItemRefs.applyInventoryLine(purchaseItem, inventory.getId());
  }

  @Mapping(target = "sellableRef", ignore = true)
  @Mapping(target = "stockRef", ignore = true)
  @Mapping(target = "name", source = "inventory.name")
  @Mapping(target = "quantity", expression = "java(item.getQuantity() != null ? java.math.BigDecimal.valueOf(item.getQuantity()) : java.math.BigDecimal.ZERO)")
  @Mapping(target = "maximumRetailPrice", source = "inventory.maximumRetailPrice")
  @Mapping(target = "priceToRetail", source = "item.priceToRetail")
  @Mapping(target = "discount", expression = "java(calculateDiscount(inventory.getMaximumRetailPrice(), item.getPriceToRetail()))")
  @Mapping(target = "saleAdditionalDiscount", expression = "java(getEffectiveSaleAdditionalDiscount(item, inventory))")
  @Mapping(target = "totalAmount", expression = "java(calculateTotalAmount(getEffectiveSellingPriceForCartItem(item), getEffectiveSaleAdditionalDiscount(item, inventory), getBillableQuantityAsDecimalForCartItem(item), inventory.getCgst(), inventory.getSgst()))")
  @Mapping(target = "sgst", source = "inventory.sgst")
  @Mapping(target = "cgst", source = "inventory.cgst")
  @Mapping(target = "schemeType", source = "item.schemeType")
  @Mapping(target = "schemePayFor", source = "item.schemePayFor")
  @Mapping(target = "schemeFree", source = "item.schemeFree")
  @Mapping(target = "schemePercentage", source = "item.schemePercentage")
  @Mapping(target = "costPrice", source = "inventory.costPrice")
  public abstract PurchaseItem toPurchaseItemFromCartItem(AddToCartRequest.CartItem item, Inventory inventory);

  @AfterMapping
  protected void setDefaultSchemeFromInventoryWhenFirstAdd(@MappingTarget PurchaseItem purchaseItem,
                                                           AddToCartRequest.CartItem item, Inventory inventory) {
    // When cart item doesn't provide scheme, set default from inventory (first-time add). Later merges keep existing.
    if (item.getSchemePayFor() != null || item.getSchemeFree() != null
        || item.getSchemeType() != null || item.getSchemePercentage() != null) {
      return; // Request provided scheme, use it (already mapped)
    }
    if (inventory.getSchemeType() == SchemeType.PERCENTAGE
        && inventory.getSchemePercentage() != null && inventory.getSchemePercentage().signum() > 0) {
      purchaseItem.setSchemeType(SchemeType.PERCENTAGE);
      purchaseItem.setSchemePercentage(inventory.getSchemePercentage());
    } else if (inventory.getSchemePayFor() != null && inventory.getSchemePayFor() > 0
        && inventory.getSchemeFree() != null && inventory.getSchemeFree() >= 0) {
      purchaseItem.setSchemeType(SchemeType.FIXED_UNITS);
      purchaseItem.setSchemePayFor(inventory.getSchemePayFor());
      purchaseItem.setSchemeFree(inventory.getSchemeFree());
      purchaseItem.setSchemePercentage(null);
    } else if (inventory.getScheme() != null && inventory.getScheme() > 0
        && getReceivedBaseCount(inventory) > 0) {
      // Legacy: scheme = free units, derive payFor/free from received
      int received = getReceivedBaseCount(inventory);
      int free = inventory.getScheme();
      int paid = received - free;
      if (paid <= 0) {
        return;
      }
      int g = gcd(paid, free);
      purchaseItem.setSchemePayFor(paid / g);
      purchaseItem.setSchemeFree(free / g);
      purchaseItem.setSchemeType(SchemeType.FIXED_UNITS);
      purchaseItem.setSchemePercentage(null);
    } else {
      return;
    }
    // Recalculate totalAmount (PERCENTAGE: scheme on price; FIXED_UNITS: ratio on quantity)
    if (purchaseItem.getPriceToRetail() != null && purchaseItem.getQuantity() != null && inventory.getShopId() != null) {
      BigDecimal effectivePrice = getEffectiveSellingPriceFromPurchaseItem(purchaseItem);
      BigDecimal billableQty = getBillableQuantityAsDecimalFromPurchaseItem(purchaseItem);
      purchaseItem.setTotalAmount(calculateTotalAmount(
          effectivePrice,
          purchaseItem.getSaleAdditionalDiscount(),
          billableQty,
          purchaseItem.getCgst(),
          purchaseItem.getSgst()
      ));
    }
    enrichPurchaseItemMargin(purchaseItem);
  }

  @AfterMapping
  protected void applyInventoryRefsFromCart(
      @MappingTarget PurchaseItem purchaseItem, AddToCartRequest.CartItem item, Inventory inventory) {
    if (inventory != null && inventory.getId() != null) {
      PurchaseItemRefs.applyInventoryLine(purchaseItem, inventory.getId());
    }
  }

  private static int gcd(int a, int b) {
    a = Math.abs(a);
    b = Math.abs(b);
    while (b != 0) {
      int t = b;
      b = a % b;
      a = t;
    }
    return a;
  }

  private int getReceivedBaseCount(Inventory inventory) {
    if (inventory.getReceivedBaseCount() != null) {
      return inventory.getReceivedBaseCount();
    }
    if (inventory.getReceivedCount() == null) {
      return 0;
    }
    int factor = 1;
    if (inventory.getUnitConversions() != null
        && inventory.getUnitConversions().getFactor() != null
        && inventory.getUnitConversions().getFactor() > 0) {
      factor = inventory.getUnitConversions().getFactor();
    }
    return inventory.getReceivedCount()
        .multiply(BigDecimal.valueOf(factor))
        .setScale(0, RoundingMode.HALF_UP)
        .intValue();
  }

  /** Billable quantity as decimal: FIXED_UNITS uses ratio schemePayFor/(schemePayFor+schemeFree) on any qty. */
  protected BigDecimal getBillableQuantityAsDecimalFromPurchaseItem(PurchaseItem item) {
    BigDecimal totalQty = item.getQuantity() != null ? item.getQuantity() : BigDecimal.ZERO;
    if (totalQty.compareTo(BigDecimal.ZERO) <= 0) return BigDecimal.ZERO;
    if (item.getSchemeType() == SchemeType.PERCENTAGE) {
      return totalQty;
    }
    if (item.getSchemeType() == SchemeType.FIXED_UNITS && item.getSchemePayFor() != null && item.getSchemePayFor() > 0
        && item.getSchemeFree() != null && item.getSchemeFree() >= 0) {
      BigDecimal payFor = BigDecimal.valueOf(item.getSchemePayFor());
      BigDecimal free = BigDecimal.valueOf(item.getSchemeFree());
      BigDecimal sum = payFor.add(free);
      if (sum.compareTo(BigDecimal.ZERO) <= 0) return totalQty;
      return totalQty.multiply(payFor).divide(sum, 4, java.math.RoundingMode.HALF_UP);
    }
    return totalQty;
  }

  /** @deprecated Use getBillableQuantityAsDecimalFromPurchaseItem for amount calculations. */
  protected int getPaidQuantityFromPurchaseItem(PurchaseItem item) {
    return getBillableQuantityAsDecimalFromPurchaseItem(item).setScale(0, java.math.RoundingMode.HALF_UP).intValue();
  }

  /** Effective selling price per unit for PurchaseItem. PERCENTAGE: priceToRetail * (1 - schemePercentage/100). */
  protected BigDecimal getEffectiveSellingPriceFromPurchaseItem(PurchaseItem item) {
    BigDecimal price = item.getPriceToRetail() != null ? item.getPriceToRetail() : BigDecimal.ZERO;
    if (item.getSchemeType() == SchemeType.PERCENTAGE && item.getSchemePercentage() != null
        && item.getSchemePercentage().signum() > 0) {
      BigDecimal pct = item.getSchemePercentage();
      return price.multiply(BigDecimal.ONE.subtract(pct.divide(BigDecimal.valueOf(100), 6, java.math.RoundingMode.HALF_UP)));
    }
    return price;
  }

  /** Billable quantity for PurchaseItem (decimal). */
  protected BigDecimal getBillableQuantityFromPurchaseItemAsDecimal(PurchaseItem item) {
    return getBillableQuantityAsDecimalFromPurchaseItem(item);
  }

  /**
   * Compute and set margin breakdown on a purchase item: costTotal, profit, marginPercent.
   * costPrice here is the landed cost from CheckoutService, and it is multiplied by the full
   * quantity, not the billable one: units given away under a sale scheme still cost us money.
   * Revenue before tax = totalAmount / (1 + tax rates); profit = revenue − cost.
   */
  public void enrichPurchaseItemMargin(PurchaseItem item) {
    if (item == null || item.getCostPrice() == null) {
      return;
    }
    BigDecimal quantity = item.getQuantity() != null ? item.getQuantity() : BigDecimal.ZERO;
    BigDecimal costTotal = item.getCostPrice().multiply(quantity).setScale(2, java.math.RoundingMode.HALF_UP);
    item.setCostTotal(costTotal);

    BigDecimal totalAmount = item.getTotalAmount();
    if (totalAmount == null || totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
      item.setProfit(BigDecimal.ZERO);
      item.setMarginPercent(null);
      return;
    }
    BigDecimal taxMultiplier = BigDecimal.ONE;
    if (item.getCgst() != null && !item.getCgst().trim().isEmpty()) {
      try {
        BigDecimal cgstRate = new BigDecimal(item.getCgst().trim()).divide(BigDecimal.valueOf(100), 4, java.math.RoundingMode.HALF_UP);
        taxMultiplier = taxMultiplier.add(cgstRate);
      } catch (NumberFormatException ignored) { }
    }
    if (item.getSgst() != null && !item.getSgst().trim().isEmpty()) {
      try {
        BigDecimal sgstRate = new BigDecimal(item.getSgst().trim()).divide(BigDecimal.valueOf(100), 4, java.math.RoundingMode.HALF_UP);
        taxMultiplier = taxMultiplier.add(sgstRate);
      } catch (NumberFormatException ignored) { }
    }
    if (taxMultiplier.compareTo(BigDecimal.ZERO) <= 0) {
      taxMultiplier = BigDecimal.ONE;
    }
    BigDecimal revenueBeforeTax = totalAmount.divide(taxMultiplier, 2, java.math.RoundingMode.HALF_UP);
    BigDecimal profit = revenueBeforeTax.subtract(costTotal).setScale(2, java.math.RoundingMode.HALF_UP);
    item.setProfit(profit);
    // Against cost, matching the purchase-level figure in CheckoutService: a
    // line and the bill it sits on must not measure the same thing two ways.
    if (costTotal.compareTo(BigDecimal.ZERO) > 0) {
      BigDecimal marginPercent = profit.multiply(BigDecimal.valueOf(100))
          .divide(costTotal, 2, java.math.RoundingMode.HALF_UP);
      item.setMarginPercent(marginPercent);
    } else {
      item.setMarginPercent(null);
    }
  }

  /** Cart item's additionalDiscount overrides inventory's when provided. */
  protected BigDecimal getEffectiveSaleAdditionalDiscount(AddToCartRequest.CartItem item, Inventory inventory) {
    return item.getSaleAdditionalDiscount() != null ? item.getSaleAdditionalDiscount() : inventory.getSaleAdditionalDiscount();
  }

  /** Billable quantity as decimal for cart item. FIXED_UNITS: qty * schemePayFor/(schemePayFor+schemeFree). */
  protected BigDecimal getBillableQuantityAsDecimalForCartItem(AddToCartRequest.CartItem item) {
    int totalQty = item.getQuantity() != null ? item.getQuantity() : 0;
    if (totalQty <= 0) return BigDecimal.ZERO;
    if (item.getSchemeType() == SchemeType.PERCENTAGE) {
      return BigDecimal.valueOf(totalQty);
    }
    if (item.getSchemePayFor() != null && item.getSchemePayFor() > 0
        && item.getSchemeFree() != null && item.getSchemeFree() >= 0) {
      BigDecimal payFor = BigDecimal.valueOf(item.getSchemePayFor());
      BigDecimal free = BigDecimal.valueOf(item.getSchemeFree());
      BigDecimal sum = payFor.add(free);
      if (sum.compareTo(BigDecimal.ZERO) <= 0) return BigDecimal.valueOf(totalQty);
      return BigDecimal.valueOf(totalQty).multiply(payFor).divide(sum, 4, java.math.RoundingMode.HALF_UP);
    }
    return BigDecimal.valueOf(totalQty);
  }

  /** @deprecated Use getBillableQuantityAsDecimalForCartItem for amount calculations. */
  protected int getPaidQuantityForCartItem(AddToCartRequest.CartItem item) {
    return getBillableQuantityAsDecimalForCartItem(item).setScale(0, java.math.RoundingMode.HALF_UP).intValue();
  }

  /** Effective selling price for cart item. PERCENTAGE: priceToRetail * (1 - schemePercentage/100). */
  protected BigDecimal getEffectiveSellingPriceForCartItem(AddToCartRequest.CartItem item) {
    BigDecimal price = item.getPriceToRetail() != null ? item.getPriceToRetail() : BigDecimal.ZERO;
    if (item.getSchemeType() == SchemeType.PERCENTAGE && item.getSchemePercentage() != null
        && item.getSchemePercentage().signum() > 0) {
      BigDecimal pct = item.getSchemePercentage();
      return price.multiply(BigDecimal.ONE.subtract(pct.divide(BigDecimal.valueOf(100), 6, java.math.RoundingMode.HALF_UP)));
    }
    return price;
  }

  /** Billable quantity for cart item (decimal). */
  protected BigDecimal getBillableQuantityForCartItemAsDecimal(AddToCartRequest.CartItem item) {
    return getBillableQuantityAsDecimalForCartItem(item);
  }

  // Helper method to calculate discount: maximumRetailPrice - priceToRetail
  protected BigDecimal calculateDiscount(BigDecimal maximumRetailPrice, BigDecimal priceToRetail) {
    if (maximumRetailPrice == null || priceToRetail == null) {
      return BigDecimal.ZERO;
    }
    BigDecimal discount = maximumRetailPrice.subtract(priceToRetail);
    return discount.compareTo(BigDecimal.ZERO) > 0 ? discount : BigDecimal.ZERO;
  }

  /**
   * Calculate totalAmount for a purchase item.
   * @param billableQuantity can be fractional (e.g. for FIXED_UNITS scheme applied as ratio).
   */
  protected BigDecimal calculateTotalAmount(BigDecimal priceToRetail, BigDecimal additionalDiscount,
                                            BigDecimal billableQuantity, String cgst, String sgst) {
    if (priceToRetail == null || billableQuantity == null || billableQuantity.compareTo(BigDecimal.ZERO) <= 0) {
      return BigDecimal.ZERO;
    }
    // Step 1: Calculate discounted/marked-up selling price per unit
    // Formula: price * (1 - additionalDiscount/100). Negative discount = markup (e.g. -2% => 1.02)
    BigDecimal discountedPricePerUnit = priceToRetail;
    if (additionalDiscount != null && additionalDiscount.compareTo(BigDecimal.ZERO) != 0) {
      BigDecimal discountMultiplier = BigDecimal.ONE.subtract(
          additionalDiscount.divide(BigDecimal.valueOf(100), 6, java.math.RoundingMode.HALF_UP)
      );
      discountedPricePerUnit = priceToRetail.multiply(discountMultiplier);
    }
    // Step 2: Multiply by billable quantity (can be fractional)
    BigDecimal totalDiscountedAmount = discountedPricePerUnit.multiply(billableQuantity);
    
    // Step 3: Add the lot's own CGST and SGST (there is no shop-level GST)
    String finalCgst = cgst;
    String finalSgst = sgst;
    
    BigDecimal taxMultiplier = BigDecimal.ONE;
    if (finalCgst != null && !finalCgst.trim().isEmpty()) {
      BigDecimal cgstRate = GstMath.parseGstRate(finalCgst).divide(BigDecimal.valueOf(100), 4, java.math.RoundingMode.HALF_UP);
      taxMultiplier = taxMultiplier.add(cgstRate);
    }
    if (finalSgst != null && !finalSgst.trim().isEmpty()) {
      BigDecimal sgstRate = GstMath.parseGstRate(finalSgst).divide(BigDecimal.valueOf(100), 4, java.math.RoundingMode.HALF_UP);
      taxMultiplier = taxMultiplier.add(sgstRate);
    }
    
    BigDecimal totalAmount = totalDiscountedAmount.multiply(taxMultiplier);
    return totalAmount.setScale(2, java.math.RoundingMode.HALF_UP);
  }

  /** Overload for integer quantity (e.g. CheckoutRequest, createPurchaseItemWithTotal). */
  protected BigDecimal calculateTotalAmount(BigDecimal priceToRetail, BigDecimal additionalDiscount,
                                            Integer quantity, String cgst, String sgst) {
    if (quantity == null) return BigDecimal.ZERO;
    return calculateTotalAmount(priceToRetail, additionalDiscount, BigDecimal.valueOf(quantity), cgst, sgst);
  }

  // Methods to create PurchaseItem
  public PurchaseItem createPurchaseItem(String inventoryId, String name, BigDecimal quantity,
                                          BigDecimal maximumRetailPrice, BigDecimal priceToRetail, BigDecimal discount) {
    PurchaseItem item = new PurchaseItem();
    PurchaseItemRefs.applyInventoryLine(item, inventoryId);
    item.setName(name);
    item.setQuantity(quantity);
    item.setMaximumRetailPrice(maximumRetailPrice);
    item.setPriceToRetail(priceToRetail);
    item.setDiscount(discount);
    item.setSaleAdditionalDiscount(null); // Not set for negative quantities
    item.setTotalAmount(BigDecimal.ZERO); // Not calculated for negative quantities
    // Note: CGST/SGST not set here as this method is used for negative quantities
    // For normal items, use toPurchaseItemFromCartItem which includes CGST/SGST from inventory
    return item;
  }
  
  /**
   * Create PurchaseItem with all fields including totalAmount calculation.
   */
  public PurchaseItem createPurchaseItemWithTotal(String inventoryId, String name, BigDecimal quantity,
                                                   BigDecimal maximumRetailPrice, BigDecimal priceToRetail, 
                                                   BigDecimal discount, BigDecimal additionalDiscount,
                                                   String cgst, String sgst) {
    PurchaseItem item = new PurchaseItem();
    PurchaseItemRefs.applyInventoryLine(item, inventoryId);
    item.setName(name);
    item.setQuantity(quantity);
    item.setMaximumRetailPrice(maximumRetailPrice);
    item.setPriceToRetail(priceToRetail);
    item.setDiscount(discount);
    item.setSaleAdditionalDiscount(additionalDiscount);
    item.setCgst(cgst);
    item.setSgst(sgst);
    item.setTotalAmount(calculateTotalAmount(priceToRetail, additionalDiscount, quantity, cgst, sgst));
    return item;
  }

  // Method to create Purchase for cart
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "invoiceNo", ignore = true)
  @Mapping(target = "businessType", source = "request.businessType")
  @Mapping(target = "billingMode", source = "billingMode")
  @Mapping(target = "userId", source = "userId")
  @Mapping(target = "shopId", source = "shopId")
  @Mapping(target = "items", source = "purchaseItems")
  @Mapping(target = "subTotal", source = "subTotal")
  @Mapping(target = "taxTotal", source = "taxTotal")
  @Mapping(target = "discountTotal", source = "discountTotal")
  @Mapping(target = "grandTotal", source = "grandTotal")
  @Mapping(target = "soldAt", expression = "java(Instant.now())")
  @Mapping(target = "valid", constant = "true")
  @Mapping(target = "status", expression = "java(PurchaseStatus.CREATED)")
  @Mapping(target = "paymentMethod", ignore = true)
  @Mapping(target = "customerId", source = "customerId")
  @Mapping(target = "createdAt", expression = "java(Instant.now())")
  @Mapping(target = "updatedAt", expression = "java(Instant.now())")
  public abstract Purchase toPurchaseForCart(AddToCartRequest request, List<PurchaseItem> purchaseItems,
                             BigDecimal subTotal, BigDecimal taxTotal,
                             BigDecimal discountTotal, BigDecimal grandTotal,
                             String shopId, String userId, String customerId, BillingMode billingMode);

  // Method to map Purchase to AddToCartResponse
  @Mapping(target = "purchaseId", source = "id")
  @Mapping(target = "invoiceNo", source = "invoiceNo")
  @Mapping(target = "businessType", source = "businessType")
  @Mapping(target = "billingMode", source = "billingMode")
  @Mapping(target = "userId", source = "userId")
  @Mapping(target = "shopId", source = "shopId")
  @Mapping(target = "items", expression = "java(purchase.getItems() != null ? purchase.getItems() : java.util.List.of())")
  @Mapping(target = "subTotal", source = "subTotal")
  @Mapping(target = "taxTotal", source = "taxTotal")
  @Mapping(target = "sgstAmount", source = "sgstAmount")
  @Mapping(target = "cgstAmount", source = "cgstAmount")
  @Mapping(target = "discountTotal", source = "discountTotal")
  @Mapping(target = "saleAdditionalDiscountTotal", source = "saleAdditionalDiscountTotal")
  @Mapping(target = "grandTotal", source = "grandTotal")
  @Mapping(target = "status", source = "status")
  @Mapping(target = "customerId", source = "customerId")
  @Mapping(target = "customerName", ignore = true)
  @Mapping(target = "customerAddress", ignore = true)
  @Mapping(target = "customerPhone", ignore = true)
  @Mapping(target = "paymentMethod", source = "paymentMethod")
  @Mapping(target = "taxSummary", ignore = true)
  public abstract AddToCartResponse toAddToCartResponse(Purchase purchase);

  @AfterMapping
  protected void populateTaxSummary(@MappingTarget AddToCartResponse response, Purchase purchase) {
    response.setTaxSummary(SaleTaxBreakdown.of(purchase).orElse(null));
  }

  @AfterMapping
  protected void populateCustomerDetails(@MappingTarget AddToCartResponse response, Purchase purchase) {
    applyLinkedCustomerDisplay(
        purchase,
        CustomerLookup.of(customerService::getCustomerById),
        response::setCustomerName,
        response::setCustomerPhone,
        response::setCustomerAddress,
        response::setCustomerGstin,
        customer -> {
          response.setCustomerDlNo(customer.getDlNo());
          response.setCustomerDlExpiry(customer.getDlExpiry());
          response.setCustomerDlExpired(customer.dlExpiredToday());
        },
        response::setCustomerPan);
  }

  @AfterMapping
  protected void populatePurchaseValuesOnCartItems(@MappingTarget AddToCartResponse response, Purchase purchase) {
    if (response.getItems() == null) return;
    // all the cart's lots in one read; the repository aspects hydrate product and pricing in batch
    Set<String> lotIds = new LinkedHashSet<>();
    for (PurchaseItem item : response.getItems()) {
      String lotId = PurchaseItemRefs.stockLotId(item);
      if (lotId != null) lotIds.add(lotId);
    }
    if (lotIds.isEmpty()) return;
    Map<String, Inventory> lots = new HashMap<>();
    for (Inventory inv : inventoryRepository.findAllById(lotIds)) {
      if (inv != null && inv.getId() != null) lots.put(inv.getId(), inv);
    }
    for (PurchaseItem item : response.getItems()) {
      String lotId = PurchaseItemRefs.stockLotId(item);
      if (lotId == null) continue;
      Inventory inv = lots.get(lotId);
      if (inv == null) continue;
      item.setPurchaseAdditionalDiscount(inv.getPurchaseAdditionalDiscount());
      item.setPurchaseSchemeType(inv.getPurchaseSchemeType());
      item.setPurchaseSchemePayFor(inv.getPurchaseSchemePayFor());
      item.setPurchaseSchemeFree(inv.getPurchaseSchemeFree());
      item.setPurchaseSchemePercentage(inv.getPurchaseSchemePercentage());
    }
  }

  // Method to map Purchase to CheckoutResponse
  @Mapping(target = "purchaseId", source = "id")
  @Mapping(target = "invoiceNo", source = "invoiceNo")
  @Mapping(target = "businessType", source = "businessType")
  @Mapping(target = "billingMode", source = "billingMode")
  @Mapping(target = "userId", source = "userId")
  @Mapping(target = "shopId", source = "shopId")
  @Mapping(target = "items", expression = "java(purchase.getItems() != null ? purchase.getItems() : java.util.List.of())")
  @Mapping(target = "subTotal", source = "subTotal")
  @Mapping(target = "taxTotal", source = "taxTotal")
  @Mapping(target = "sgstAmount", source = "sgstAmount")
  @Mapping(target = "cgstAmount", source = "cgstAmount")
  @Mapping(target = "discountTotal", source = "discountTotal")
  @Mapping(target = "saleAdditionalDiscountTotal", source = "saleAdditionalDiscountTotal")
  @Mapping(target = "grandTotal", source = "grandTotal")
  @Mapping(target = "paymentMethod", source = "paymentMethod")
  @Mapping(target = "status", source = "status")
  @Mapping(target = "customerId", source = "customerId")
  @Mapping(target = "customerName", ignore = true)
  @Mapping(target = "customerAddress", ignore = true)
  @Mapping(target = "customerPhone", ignore = true)
  @Mapping(target = "creditEntryId", ignore = true)
  public abstract CheckoutResponse toCheckoutResponse(Purchase purchase);

  /**
   * The GST choice in force for each charge and where it came from, so the screen can pre-fill
   * the picker and say "as last time". One shop read per response; a shop that cannot be read is
   * treated as having no GSTIN.
   */
  @AfterMapping
  protected void resolveChargeChoices(@MappingTarget CheckoutResponse response, Purchase purchase) {
    SaleChargeChoices.Resolved r = resolveChargeChoices(purchase);
    response.setDeliveryChargeGst(r.delivery());
    response.setDeliveryChargeGstSource(r.deliverySource().name());
    response.setOtherChargesGst(r.other());
    response.setOtherChargesGstSource(r.otherSource().name());
    response.setTaxApplicable(r.taxApplicable());
  }

  @AfterMapping
  protected void resolveChargeChoices(@MappingTarget AddToCartResponse response, Purchase purchase) {
    SaleChargeChoices.Resolved r = resolveChargeChoices(purchase);
    response.setDeliveryChargeGst(r.delivery());
    response.setDeliveryChargeGstSource(r.deliverySource().name());
    response.setOtherChargesGst(r.other());
    response.setOtherChargesGstSource(r.otherSource().name());
    response.setTaxApplicable(r.taxApplicable());
  }

  private SaleChargeChoices.Resolved resolveChargeChoices(Purchase purchase) {
    Shop shop = null;
    if (shopRepository != null && StringUtils.hasText(purchase.getShopId())) {
      try {
        shop = shopRepository.findById(purchase.getShopId()).orElse(null);
      } catch (Exception ignored) {
        shop = null;
      }
    }
    return SaleChargeChoices.resolve(
        purchase, shop, CheckoutUtils.isTaxApplicable(purchase.getBillingMode()));
  }

  @AfterMapping
  protected void populateCustomerDetails(@MappingTarget CheckoutResponse response, Purchase purchase) {
    applyLinkedCustomerDisplay(
        purchase,
        CustomerLookup.of(customerService::getCustomerById),
        response::setCustomerName,
        response::setCustomerPhone,
        response::setCustomerAddress,
        null,
        null,
        null);
  }

  // Method to map Purchase to PurchaseSummaryDto
  @Mapping(target = "purchaseId", source = "id")
  @Mapping(target = "invoiceNo", source = "invoiceNo")
  @Mapping(target = "businessType", source = "businessType")
  @Mapping(target = "billingMode", source = "billingMode")
  @Mapping(target = "userId", source = "userId")
  @Mapping(target = "shopId", source = "shopId")
  @Mapping(target = "items", expression = "java(purchase.getItems() != null ? purchase.getItems() : java.util.List.of())")
  @Mapping(target = "subTotal", source = "subTotal")
  @Mapping(target = "taxTotal", source = "taxTotal")
  @Mapping(target = "sgstAmount", source = "sgstAmount")
  @Mapping(target = "cgstAmount", source = "cgstAmount")
  @Mapping(target = "discountTotal", source = "discountTotal")
  @Mapping(target = "saleAdditionalDiscountTotal", source = "saleAdditionalDiscountTotal")
  @Mapping(target = "grandTotal", source = "grandTotal")
  @Mapping(target = "soldAt", source = "soldAt")
  @Mapping(target = "status", source = "status")
  @Mapping(target = "paymentMethod", source = "paymentMethod")
  @Mapping(target = "customerId", source = "customerId")
  @Mapping(target = "customerName", ignore = true)
  @Mapping(target = "customerAddress", ignore = true)
  @Mapping(target = "customerPhone", ignore = true)
  @Mapping(target = "taxSummary", ignore = true)
  protected abstract PurchaseSummaryDto toPurchaseSummaryDto(Purchase purchase, @Context CustomerLookup customers);

  /** One purchase; looks its customer up on its own. */
  public PurchaseSummaryDto toPurchaseSummaryDto(Purchase purchase) {
    return toPurchaseSummaryDto(purchase, CustomerLookup.of(customerService::getCustomerById));
  }

  /**
   * A page of purchases with their linked customers fetched in one query, instead of one customer
   * lookup per row (History list, purchase search).
   */
  public List<PurchaseSummaryDto> toPurchaseSummaryDtos(List<Purchase> purchases) {
    if (purchases == null || purchases.isEmpty()) {
      return List.of();
    }
    Map<String, Customer> byId = customerService.getCustomersByIds(
        purchases.stream().map(Purchase::getCustomerId).toList());
    CustomerLookup lookup =
        CustomerLookup.of(id -> Optional.ofNullable(id == null ? null : byId.get(id.trim())));
    return purchases.stream().map(p -> toPurchaseSummaryDto(p, lookup)).toList();
  }

  @AfterMapping
  protected void populateTaxSummary(@MappingTarget PurchaseSummaryDto dto, Purchase purchase) {
    dto.setTaxSummary(SaleTaxBreakdown.of(purchase).orElse(null));
  }

  @AfterMapping
  protected void populateCustomerDetails(
      @MappingTarget PurchaseSummaryDto dto, Purchase purchase, @Context CustomerLookup customers) {
    applyLinkedCustomerDisplay(
        purchase,
        customers,
        dto::setCustomerName,
        dto::setCustomerPhone,
        dto::setCustomerAddress,
        null,
        null,
        null);
  }

  /**
   * CRM identity stays on {@code customerId} (including General Customer for walk-in). API display
   * name prefers the purchase overlay so the UI never shows "General Customer".
   */
  private void applyLinkedCustomerDisplay(
      Purchase purchase,
      CustomerLookup customers,
      java.util.function.Consumer<String> setName,
      java.util.function.Consumer<String> setPhone,
      java.util.function.Consumer<String> setAddress,
      java.util.function.Consumer<String> setGstin,
      java.util.function.Consumer<Customer> setLicence,
      java.util.function.Consumer<String> setPan) {
    String overlay = PurchaseCustomerRequests.sanitizedDisplayName(purchase.getCustomerName());
    if (purchase.getCustomerId() != null && !purchase.getCustomerId().trim().isEmpty()) {
      var found = customers.find(purchase.getCustomerId());
      if (found.isPresent()) {
        var customer = found.get();
        if (customer.isGeneralCustomer()) {
          if (overlay != null) {
            applyStoredCustomerLabel(overlay, setName, setPhone);
          }
          return;
        }
        setName.accept(overlay != null ? overlay : customer.getName());
        setPhone.accept(customer.getPhone());
        setAddress.accept(customer.getAddress());
        if (setGstin != null) {
          setGstin.accept(customer.getGstin());
        }
        if (setLicence != null) {
          setLicence.accept(customer);
        }
        if (setPan != null) {
          setPan.accept(customer.getPan());
        }
        return;
      }
    }
    if (overlay != null) {
      applyStoredCustomerLabel(overlay, setName, setPhone);
    }
  }

  private static void applyStoredCustomerLabel(
      String stored,
      java.util.function.Consumer<String> setName,
      java.util.function.Consumer<String> setPhone) {
    if (isPhoneLikeCustomerLabel(stored)) {
      setPhone.accept(stored);
    } else {
      setName.accept(stored);
    }
  }

  private static boolean isPhoneLikeCustomerLabel(String value) {
    if (value == null || value.isBlank()) {
      return false;
    }
    String digits = value.replaceAll("\\D", "");
    return digits.length() >= 7 && digits.length() <= 15
        && value.matches("^[+]?[\\d\\s-]+$");
  }

  /**
   * Build paginated purchase list response. Use empty list for empty result.
   */
  public PurchaseListResponse toPurchaseListResponse(List<PurchaseSummaryDto> purchases,
      int page, int limit, long total, int totalPages) {
    PurchaseListResponse response = new PurchaseListResponse();
    response.setPurchases(purchases != null ? purchases : Collections.emptyList());
    response.setPage(page);
    response.setLimit(limit);
    response.setTotal(total);
    response.setTotalPages(totalPages);
    return response;
  }
}

