package com.inventory.user.service;

import com.inventory.user.domain.model.AdminSession;
import com.inventory.user.domain.model.AdminUser;

/** The admin behind a request and the session they used. */
public record AdminAuthentication(AdminUser admin, AdminSession session) {

  public String adminId() {
    return admin.getId();
  }
}
