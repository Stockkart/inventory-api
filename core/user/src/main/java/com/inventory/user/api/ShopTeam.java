package com.inventory.user.api;

import java.util.Collection;
import java.util.Map;

/**
 * Whether a shop has people besides its owner, for other modules (guided-tour R5.2). The
 * implementation is {@code com.inventory.user.service.api.ShopTeamImpl}.
 */
public interface ShopTeam {

  /**
   * True when the shop has an active member other than {@code userId}, or an invitation that is
   * still waiting for an answer. Two existence checks at most; false for a null shop or user.
   */
  boolean hasStaff(String shopId, String userId);

  /**
   * Display names of logins by user id, one read (the Barcodes page shows who asked for a
   * delete). Unknown ids are left out; null or empty input reads nothing.
   */
  Map<String, String> namesOf(Collection<String> userIds);
}
