package com.inventory.product.service;

import com.inventory.common.constants.ChargeGst;
import com.inventory.common.constants.PurchaseTaxTreatment;
import com.inventory.product.rest.dto.request.CreateInventoryItemRequest;
import com.inventory.user.domain.model.Vendor;
import com.inventory.user.domain.repository.VendorRepository;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Whether a supplier bill's line amounts already contain the tax.
 *
 * <p>In order: what the bill states; else what its lines show; else the vendor's usual
 * convention. The lines are read by cost against MRP. MRP always includes GST, so a cost equal to
 * the MRP has the tax inside it (the supplier billed at MRP), and a cost below the MRP does not
 * (the tax is added on top). A treatment chosen on the bill, or taken from the vendor, is still
 * checked against the lines, and a disagreement is reported rather than saved quietly. Shared by
 * stock-in and its preview so both read a bill the same way.
 */
@Component
@RequiredArgsConstructor
public class PurchaseTaxTreatmentResolver {

  /** Where the treatment applied to a bill came from. */
  public enum Source { STATED, LINES, VENDOR, NONE }

  /**
   * The treatment applied, null read as exclusive, where it came from, and what the lines say.
   *
   * @param fromLines what cost against MRP says, or null when the lines cannot decide
   * @param conflict true when the treatment applied (chosen on the bill or the vendor's usual)
   *     contradicts the lines -- the bill is then not saved until the operator confirms it
   */
  public record Resolved(
      PurchaseTaxTreatment treatment, Source source, PurchaseTaxTreatment fromLines,
      boolean conflict) {

    /** Why the lines disagree, for the operator; null when they do not. */
    public String conflictMessage() {
      if (!conflict) {
        return null;
      }
      String prices = fromLines == PurchaseTaxTreatment.INCLUSIVE
          ? "The entered prices are equal to the MRP."
          : "The entered prices are lower than the MRP.";
      String setting = treatment == PurchaseTaxTreatment.INCLUSIVE
          ? "GST is already included in the price"
          : "GST is added to the price";
      String whose = source == Source.VENDOR
          ? "this vendor's usual \u201c" + setting + "\u201d setting"
          : "the selected \u201c" + setting + "\u201d setting";
      return prices + " This may be correct, but it does not match " + whose
          + ". Please verify the supplier bill before continuing.";
    }
  }

  private final VendorRepository vendorRepository;

  public PurchaseTaxTreatment taxTreatmentFor(
      PurchaseTaxTreatment stated, String vendorId, List<CreateInventoryItemRequest> items) {
    return resolve(stated, vendorId, items).treatment();
  }

  public Resolved resolve(
      PurchaseTaxTreatment stated, String vendorId, List<CreateInventoryItemRequest> items) {
    PurchaseTaxTreatment fromLines = fromLines(items);
    if (stated != null) {
      return new Resolved(stated, Source.STATED, fromLines, disagrees(stated, fromLines));
    }
    if (fromLines != null) {
      return new Resolved(fromLines, Source.LINES, fromLines, false);
    }
    if (StringUtils.hasText(vendorId)) {
      PurchaseTaxTreatment usual = vendorRepository.findById(vendorId.trim())
          .map(Vendor::getDefaultTaxTreatment)
          .orElse(null);
      if (usual != null) {
        return new Resolved(usual, Source.VENDOR, fromLines, disagrees(usual, fromLines));
      }
    }
    return new Resolved(null, Source.NONE, fromLines, false);
  }

  /** How a vendor's last bills charged GST on shipping and on other charges; nulls when unknown. */
  public record UsualChargeGst(ChargeGst shipping, ChargeGst other) {}

  /**
   * How this vendor usually charges GST on shipping and other charges, read from the vendor the
   * same way its usual treatment is. Both null for an unknown vendor or one that never said.
   */
  public UsualChargeGst usualChargeGst(String vendorId) {
    if (!StringUtils.hasText(vendorId)) {
      return new UsualChargeGst(null, null);
    }
    return vendorRepository.findById(vendorId.trim())
        .map(v -> new UsualChargeGst(v.getDefaultShippingGst(), v.getDefaultOtherChargesGst()))
        .orElse(new UsualChargeGst(null, null));
  }

  private static boolean disagrees(PurchaseTaxTreatment applied, PurchaseTaxTreatment fromLines) {
    return fromLines != null && applied != fromLines;
  }

  /**
   * INCLUSIVE when every line that has both a cost and an MRP is costed at the MRP, EXCLUSIVE when
   * every such line is costed below it. Null when no line has both, or the lines disagree -- a bill
   * is one convention, so a mix means a line was keyed wrong and the lines cannot decide.
   */
  static PurchaseTaxTreatment fromLines(List<CreateInventoryItemRequest> items) {
    if (items == null) {
      return null;
    }
    int atMrp = 0;
    int belowMrp = 0;
    for (CreateInventoryItemRequest item : items) {
      BigDecimal cost = item.getCostPrice();
      BigDecimal mrp = item.getMaximumRetailPrice();
      if (cost == null || mrp == null || cost.signum() <= 0 || mrp.signum() <= 0) {
        continue;
      }
      int compared = cost.compareTo(mrp);
      if (compared == 0) {
        atMrp++;
      } else if (compared < 0) {
        belowMrp++;
      }
    }
    if (atMrp > 0 && belowMrp == 0) {
      return PurchaseTaxTreatment.INCLUSIVE;
    }
    if (belowMrp > 0 && atMrp == 0) {
      return PurchaseTaxTreatment.EXCLUSIVE;
    }
    return null;
  }
}
