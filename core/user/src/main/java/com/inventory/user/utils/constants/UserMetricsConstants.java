package com.inventory.user.utils.constants;

public final class UserMetricsConstants {

  private UserMetricsConstants() {}

  public static final String MODULE = "user";

  public static final String AUTH_TOTAL = "inventory_user_auth_total";
  public static final String SHOPS_CREATED = "inventory_user_shops_created_total";
  public static final String SHOP_SWITCH = "inventory_user_shop_switch_total";
  public static final String CUSTOMERS_TOTAL = "inventory_user_customers_total";
  public static final String VENDORS_TOTAL = "inventory_user_vendors_total";
  public static final String INVITATIONS_TOTAL = "inventory_user_invitations_total";
  public static final String JOIN_REQUESTS_TOTAL = "inventory_user_join_requests_total";
  public static final String RBAC_UPDATES_TOTAL = "inventory_user_rbac_updates_total";
  /** The overall daily cap on sign-up OTP e-mails refused a request. */
  public static final String SIGNUP_OTP_CAP_HIT = "inventory_user_signup_otp_cap_hit_total";
}
