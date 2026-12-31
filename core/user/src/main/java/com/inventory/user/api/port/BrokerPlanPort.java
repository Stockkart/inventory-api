package com.inventory.user.api.port;

import java.util.Collection;
import java.util.Set;

/** Answered by the plan module, which owns the catalogue: brokers may not be given rights on HR plans. */
public interface BrokerPlanPort {

  /** Those of {@code planCodes} that are HR plans; unknown codes are left out. */
  Set<String> hrPlanCodes(Collection<String> planCodes);
}
