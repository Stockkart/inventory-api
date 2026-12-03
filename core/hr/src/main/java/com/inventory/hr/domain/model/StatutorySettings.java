package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.ProfessionalTaxState;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * PF, ESI and professional tax switches of a shop (statutory T1). Each is off until the owner
 * switches it on; the rates live in {@code StatutoryRates} with the dates they start.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class StatutorySettings {

  /** Employee and employer PF, 12 % each of PF wages up to the ceiling. null = off. */
  private Boolean pfEnabled;
  /** Employee 0.75 % and employer 3.25 % ESI for people within the ESI limit. null = off. */
  private Boolean esiEnabled;
  /** Professional tax by {@link #ptState}'s slabs. null = off. */
  private Boolean ptEnabled;
  /** Needed when {@link #ptEnabled}. */
  private ProfessionalTaxState ptState;
}
