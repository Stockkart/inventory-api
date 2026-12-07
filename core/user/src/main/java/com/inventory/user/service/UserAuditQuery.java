package com.inventory.user.service;

import com.inventory.user.domain.model.UserRole;

/** Checked parameters of the admin Users audit list. */
public record UserAuditQuery(String query, UserRole role, String shopId, Boolean active, Membership membership,
    Boolean multiShop, Sort sort, int page, int size) {

  /** Which kind of active membership a user has. */
  public enum Membership {
    /** An active membership with relationship OWNER. */
    OWNER,
    /** An active INVITED membership and no active OWNER one. */
    INVITED,
    /** No active membership. */
    NONE
  }

  public enum Sort {
    CREATED_AT,
    NAME
  }
}
