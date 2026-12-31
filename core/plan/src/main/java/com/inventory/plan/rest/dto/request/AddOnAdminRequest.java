package com.inventory.plan.rest.dto.request;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.plan.domain.model.AddOnBillingType;
import com.inventory.plan.domain.model.AddOnGrantType;
import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Create or full edit. {@code code}, {@code grantType}, {@code verticalId} and {@code planCode} are
 * fixed after create.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AddOnAdminRequest {

  private String code;
  private String name;
  private String description;
  private BigDecimal price;
  private AddOnBillingType billingType;
  private AddOnGrantType grantType;
  private PlanFeature grantsFeature;
  private Integer grantsQuantity;
  /** Null: derived from the grant type (feature add-ons are not stackable, the rest are). */
  private Boolean stackable;
  private Integer maxQuantity;
  private Integer displayOrder;
  /** "hr", or null for every vertical except HR; on edit null keeps the stored value. */
  private String verticalId;
  /** STAFF add-ons only: the HR plan's code. Null otherwise; on edit null keeps the stored value. */
  private String planCode;
}
