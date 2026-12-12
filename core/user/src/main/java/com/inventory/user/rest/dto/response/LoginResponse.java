package com.inventory.user.rest.dto.response;

import com.inventory.user.domain.model.UserRole;
import lombok.Data;

import java.time.Instant;
import java.util.List;

@Data
public class LoginResponse {
  String accessToken;
  String refreshToken;
  UserSummary user;
  ShopInfo shop;

  @Data
  public static class UserSummary {
    String userId;
    UserRole role;
    String shopId;
    String email;
    String name;
    String phone;
    Boolean active;
    Instant createdAt;
    /** Page tours and checklists this user has finished or dismissed (guided-tour R4.1). */
    List<String> seenGuides;
  }

  @Data
  public static class ShopInfo {
    String name;
  }
}
