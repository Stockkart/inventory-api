package com.inventory.product.rest.controller;

import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import com.inventory.product.service.vertical.MenuPhotoService;
import com.inventory.product.rest.dto.request.MenuAvailabilityRequest;
import com.inventory.product.rest.dto.response.MenuAvailabilityResponse;
import com.inventory.product.rest.dto.response.MenuPhotoResponse;
import com.inventory.product.assets.StoredAsset;
import com.inventory.common.heavy.HeavyRequest;
import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.request.RegisterShopRequest;
import com.inventory.product.rest.dto.request.ShopApprovalRequest;
import com.inventory.product.rest.dto.request.UpdateShopRequest;
import com.inventory.product.rest.dto.request.UpsertShopMenuRequest;
import com.inventory.product.rest.dto.response.GettingStartedResponse;
import com.inventory.product.rest.dto.response.SellCatalogResponse;
import com.inventory.product.rest.dto.response.ShopApprovalResponse;
import com.inventory.product.rest.dto.response.ShopDetailResponse;
import com.inventory.product.rest.dto.response.ShopMenuResponse;
import com.inventory.product.rest.dto.response.ShopRegistrationResponse;
import com.inventory.product.rest.dto.response.ShopSchemaResponse;
import com.inventory.product.service.GettingStartedService;
import com.inventory.product.service.ShopService;
import com.inventory.product.service.vertical.ShopCapabilityService;
import com.inventory.product.service.vertical.ShopSellCatalogService;
import com.inventory.product.service.vertical.ShopMenuAvailabilityService;
import com.inventory.product.service.vertical.ShopMenuService;
import com.inventory.product.service.vertical.VerticalSchemaService;
import com.inventory.pluginengine.capabilities.ShopUiCapabilities;
import com.inventory.user.domain.model.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/api/v1/shops")
public class ShopController {

  @Autowired
  private ShopService shopService;

  @Autowired
  private VerticalSchemaService verticalSchemaService;

  @Autowired
  private ShopCapabilityService shopCapabilityService;

  @Autowired
  private ShopMenuService shopMenuService;

  @Autowired private ShopMenuAvailabilityService menuAvailabilityService;


  @Autowired
  private MenuPhotoService menuPhotoService;

  @Autowired
  private ShopSellCatalogService shopSellCatalogService;

  @Autowired
  private GettingStartedService gettingStartedService;

  @PostMapping("/register")
  public ResponseEntity<ApiResponse<ShopRegistrationResponse>> register(@RequestBody RegisterShopRequest request,
                                                                        HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    return ResponseEntity.ok(ApiResponse.success(shopService.register(request, userId)));
  }

  /** Platform-admin action: only SUPER_USER (Stockkart staff) callers; others get 403. */
  @PostMapping("/admin/shops/{shopId}/approve")
  public ResponseEntity<ApiResponse<ShopApprovalResponse>> approve(@PathVariable String shopId,
                                                                   @RequestBody ShopApprovalRequest request,
                                                                   HttpServletRequest httpRequest) {
    UserRole callerRole = (UserRole) httpRequest.getAttribute("userRole");
    String actorUserId = (String) httpRequest.getAttribute("userId");
    return ResponseEntity.ok(
        ApiResponse.success(shopService.approve(shopId, request, callerRole, actorUserId)));
  }

  @GetMapping("/active-shop")
  public ResponseEntity<ApiResponse<ShopDetailResponse>> getActiveShop(
      HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    return ResponseEntity.ok(ApiResponse.success(shopService.getShopDetail(shopId, userId)));
  }

  @PatchMapping("/active-shop")
  public ResponseEntity<ApiResponse<ShopDetailResponse>> updateActiveShop(
      @RequestBody UpdateShopRequest request,
      HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    return ResponseEntity.ok(ApiResponse.success(shopService.update(shopId, request, userId)));
  }

  /** Schema for the authenticated shop's vertical (server resolves verticalId from Shop). */
  @GetMapping("/me/schema")
  public ResponseEntity<ApiResponse<ShopSchemaResponse>> getShopSchema(
      @RequestParam(name = "mode", defaultValue = "regular") String mode,
      HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    return ResponseEntity.ok(
        ApiResponse.success(verticalSchemaService.getShopSchema(shopId, userId, mode)));
  }

  /** UI capabilities for the authenticated shop (nav, sell surface, features). */
  @GetMapping("/me/capabilities")
  public ResponseEntity<ApiResponse<ShopUiCapabilities>> getShopCapabilities(
      HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    return ResponseEntity.ok(
        ApiResponse.success(shopCapabilityService.getShopCapabilities(shopId, userId)));
  }

  /**
   * The owner's "Get started" card (guided-tour R5.2): has the active shop a product, a sale,
   * saved invoice settings and staff. Shop and user come from the session; 403 for anyone but the
   * shop's owner.
   */
  @GetMapping("/me/getting-started")
  public ResponseEntity<ApiResponse<GettingStartedResponse>> getGettingStarted(
      HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    return ResponseEntity.ok(ApiResponse.success(gettingStartedService.status(shopId, userId)));
  }

  /** Full menu document for menu-billing verticals (cafe, …). */
  @GetMapping("/me/menu")
  public ResponseEntity<ApiResponse<ShopMenuResponse>> getShopMenu(HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    return ResponseEntity.ok(ApiResponse.success(shopMenuService.getShopMenu(shopId, userId)));
  }

  /** Mark dishes available or sold out. Any member of the shop; changes nothing else. */
  @PatchMapping("/me/menu/availability")
  public ResponseEntity<ApiResponse<MenuAvailabilityResponse>> setMenuAvailability(
      @RequestBody MenuAvailabilityRequest request, HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    return ResponseEntity.ok(
        ApiResponse.success(menuAvailabilityService.setAvailability(shopId, userId, request)));
  }

  @PutMapping("/me/menu")
  public ResponseEntity<ApiResponse<ShopMenuResponse>> upsertShopMenu(
      @RequestBody UpsertShopMenuRequest request, HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    return ResponseEntity.ok(
        ApiResponse.success(shopMenuService.upsertShopMenu(shopId, userId, request)));
  }

  /**
   * Uploads a dish photo ({@code multipart/form-data}, part {@code file}; PNG or JPEG, at most
   * 2 MB). Owner, admin or manager only. The returned key goes on a dish with the next menu save.
   */
  @HeavyRequest(HeavyKind.IMPORT)
  @PutMapping(value = "/me/menu/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<ApiResponse<MenuPhotoResponse>> uploadMenuPhoto(
      @RequestParam(value = "file", required = false) MultipartFile file,
      @RequestParam(value = "kind", required = false) String kind,
      HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    // kind=logo: the guest menu's shop logo, kept smaller than a dish photo (cafe menu logo).
    MenuPhotoService.ImageBoxChoice box =
        "logo".equals(kind) ? MenuPhotoService.ImageBoxChoice.LOGO : MenuPhotoService.ImageBoxChoice.DISH;
    return ResponseEntity.ok(ApiResponse.success(menuPhotoService.upload(shopId, userId, file, box.box())));
  }

  /** A dish photo, for any member of the shop. Never cached by a shared cache, never sniffed. */
  @GetMapping("/me/menu/photos")
  public ResponseEntity<byte[]> getMenuPhoto(
      @RequestParam("key") String key, HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    StoredAsset photo = menuPhotoService.get(shopId, userId, key);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.parseMediaType(photo.contentType()));
    headers.setCacheControl("private, no-store");
    headers.set("X-Content-Type-Options", "nosniff");
    return ResponseEntity.ok().headers(headers).body(photo.bytes());
  }

  /** Menu + direct-sell stock for the cashier sell surface (cafe). */
  @GetMapping("/me/sell-catalog")
  public ResponseEntity<ApiResponse<SellCatalogResponse>> getSellCatalog(
      @RequestParam(name = "q", required = false) String query,
      HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    String shopId = (String) httpRequest.getAttribute("shopId");
    return ResponseEntity.ok(
        ApiResponse.success(shopSellCatalogService.getSellCatalog(shopId, userId, query)));
  }
}

