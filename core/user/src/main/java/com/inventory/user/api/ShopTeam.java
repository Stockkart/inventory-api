package com.inventory.user.api;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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

  /**
   * Display names of the shop's active logins (owner and members), for screens that only say who
   * did something (the captain of a cafe table, cafe-dine-in-ux I6). One membership read and one
   * users read; trimmed, without blanks or repeats, sorted. Empty for a null shop.
   */
  List<String> activeLoginNames(String shopId);

  /** The login's active membership in the shop, one read; empty when it has none. */
  Optional<Member> member(String shopId, String userId);

  /**
   * A login's place in a shop.
   *
   * @param role the role name in this shop ({@code ADMIN}, {@code WORKER}, …); null when unset
   */
  record Member(String role, boolean owner) {}
}
