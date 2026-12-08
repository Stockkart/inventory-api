package com.inventory.user.service;

/** Who is changing something: an admin or a broker. */
public record Actor(String type, String id) {

  public static final String ADMIN = "ADMIN";
  public static final String BROKER = "BROKER";

  public static Actor admin(String id) {
    return new Actor(ADMIN, id);
  }

  public static Actor broker(String id) {
    return new Actor(BROKER, id);
  }

  public boolean isAdmin() {
    return ADMIN.equals(type);
  }
}
