package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ResourceExistsException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafePaymentTiming;
import com.inventory.product.domain.model.CafeQrSettings;
import com.inventory.product.domain.model.CafeTable;
import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.CafeQrSettingsRequest;
import com.inventory.product.rest.dto.request.CafeTableRequest;
import com.inventory.product.rest.dto.response.CafeQrSettingsResponse;
import com.inventory.product.rest.dto.response.CafeTableResponse;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.mockito.ArgumentCaptor;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CafeTableServiceTest {

  private static final String SHOP = "shop-1";

  private CafeTableRepository tables;
  private CafeTableOccupancy occupancy;
  private CafeQrSettingsRepository settings;
  private ShopRepository shops;
  private MongoTemplate template;
  private CafeTableService service;

  @BeforeEach
  void setUp() {
    tables = mock(CafeTableRepository.class);
    occupancy = mock(CafeTableOccupancy.class);
    settings = mock(CafeQrSettingsRepository.class);
    shops = mock(ShopRepository.class);
    shopNamed("Cafe Shop Shlok");
    when(tables.save(any(CafeTable.class))).thenAnswer(i -> {
      CafeTable t = i.getArgument(0);
      if (t.getId() == null) {
        t.setId("t-" + System.nanoTime());
      }
      return t;
    });
    when(settings.save(any(CafeQrSettings.class))).thenAnswer(i -> i.getArgument(0));
    template = mock(MongoTemplate.class);
    service = new CafeTableService(tables, occupancy, settings, shops, template, "https://app.example.com/,https://desktop.example.com", "");
  }

  private static CafeTableRequest named(String name) {
    CafeTableRequest r = new CafeTableRequest();
    r.setName(name);
    return r;
  }

  /** What the database returns after the targeted write: the table with these fields applied. */
  private void writeReturns(CafeTable after) {
    when(template.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTable.class)))
        .thenReturn(after);
  }

  private Update writtenUpdate() {
    ArgumentCaptor<Update> c = ArgumentCaptor.forClass(Update.class);
    verify(template).findAndModify(any(Query.class), c.capture(), any(FindAndModifyOptions.class), eq(CafeTable.class));
    return c.getValue();
  }

  private static CafeTable existing(String id, String name) {
    CafeTable t = new CafeTable();
    t.setId(id);
    t.setShopId(SHOP);
    t.setName(name);
    t.setNameKey(name.toLowerCase());
    t.setQrToken("old-token");
    return t;
  }

  @Test
  void createTrimsTheNameAndIssuesAnUnguessableToken() {
    CafeTableResponse made = service.create(SHOP, named("  Garden 2  "));
    assertEquals("Garden 2", made.getName());
    assertTrue(made.isActive());
    assertEquals(22, made.getQrToken().length(), "128 bits, URL-safe base64, no padding");
    assertTrue(made.getQrToken().matches("[A-Za-z0-9_-]{22}"));
    CafeTableResponse other = service.create(SHOP, named("Garden 3"));
    assertNotEquals(made.getQrToken(), other.getQrToken());
  }

  @Test
  void theGuestLinkUsesTheFirstClientOriginAndTheToken() {
    CafeTableResponse made = service.create(SHOP, named("T9"));
    assertEquals("https://app.example.com/cafe-shop-shlok/" + made.getQrToken(), made.getOrderUrl());
    CafeTableService withGuestHost =
        new CafeTableService(tables, occupancy, settings, shops, template, "https://app.example.com", "https://order.example.com");
    CafeTableResponse guestMade = withGuestHost.create(SHOP, named("T10"));
    assertEquals("https://order.example.com/cafe-shop-shlok/" + guestMade.getQrToken(), guestMade.getOrderUrl());
  }

  @Test
  void theLinkKeepsTheShortFormWhenTheShopNameHasNothingToRead() {
    for (String name : new String[] {"चाय की दुकान", "   ", "T", null}) {
      shopNamed(name);
      CafeTableResponse made = service.create(SHOP, named("T" + System.nanoTime()));
      assertEquals("https://app.example.com/t/" + made.getQrToken(), made.getOrderUrl(), "name: " + name);
    }
  }

  @Test
  void theLinkKeepsTheShortFormWhenTheShopCannotBeRead() {
    when(shops.findById(SHOP)).thenReturn(Optional.empty());
    CafeTableResponse made = service.create(SHOP, named("T11"));
    assertEquals("https://app.example.com/t/" + made.getQrToken(), made.getOrderUrl());
  }

  @Test
  void regeneratingTheQrKeepsTheShopNameInTheNewLink() {
    when(tables.findByIdAndShopId("tbl", SHOP)).thenReturn(Optional.of(existing("tbl", "T1")));
    CafeTable after = existing("tbl", "T1");
    after.setQrToken("brand-new-token");
    writeReturns(after);
    assertEquals(
        "https://app.example.com/cafe-shop-shlok/brand-new-token", service.regenerateQr(SHOP, "tbl").getOrderUrl());
  }

  private void shopNamed(String name) {
    Shop shop = new Shop();
    shop.setName(name);
    when(shops.findById(SHOP)).thenReturn(Optional.of(shop));
  }

  @Test
  void aBlankOrTooLongNameIsRefused() {
    assertThrows(ValidationException.class, () -> service.create(SHOP, named("   ")));
    assertThrows(ValidationException.class, () -> service.create(SHOP, named(null)));
    assertThrows(ValidationException.class, () -> service.create(SHOP, named("x".repeat(41))));
  }

  @Test
  void twoTablesCannotShareANameWhateverTheCase() {
    when(tables.existsByShopIdAndNameKey(SHOP, "t1")).thenReturn(true);
    assertThrows(ResourceExistsException.class, () -> service.create(SHOP, named("T1")));
    verify(tables, never()).save(any());
  }

  @Test
  void aShopCannotHoldMoreThan200Tables() {
    when(tables.countByShopId(SHOP)).thenReturn(200L);
    assertThrows(ValidationException.class, () -> service.create(SHOP, named("One more")));
  }

  @Test
  void renameKeepsTheToken() {
    CafeTable t = existing("t1", "T1");
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(t));
    CafeTable after = existing("t1", "Window");
    writeReturns(after);
    CafeTableResponse renamed = service.update(SHOP, "t1", named("Window"));
    assertEquals("Window", renamed.getName());
    Document set = writtenUpdate().getUpdateObject().get("$set", Document.class);
    assertEquals("window", set.get("nameKey"));
    assertFalse(set.containsKey("qrToken"), "a rename must not rewrite the token");
  }

  @Test
  void aTableCanBeDisabledAndOtherFieldsStayWhenNotSent() {
    CafeTable t = existing("t1", "T1");
    t.setSortOrder(4);
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(t));
    CafeTable after = existing("t1", "T1");
    after.setSortOrder(4);
    after.setActive(false);
    writeReturns(after);
    CafeTableRequest r = new CafeTableRequest();
    r.setActive(false);
    CafeTableResponse out = service.update(SHOP, "t1", r);
    assertFalse(out.isActive());
    Document set = writtenUpdate().getUpdateObject().get("$set", Document.class);
    assertEquals(false, set.get("active"));
    assertFalse(set.containsKey("name"));
    assertFalse(set.containsKey("sortOrder"));
  }

  @Test
  void aTableTakesAThemeColour() {
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(existing("t1", "T1")));
    CafeTable after = existing("t1", "T1");
    after.setColor("teal");
    writeReturns(after);
    CafeTableRequest r = new CafeTableRequest();
    r.setColor("teal");
    assertEquals("teal", service.update(SHOP, "t1", r).getColor());
    assertEquals("teal", writtenUpdate().getUpdateObject().get("$set", Document.class).get("color"));
  }

  @Test
  void anEmptyColourGoesBackToTheAppsOwn() {
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(existing("t1", "T1")));
    writeReturns(existing("t1", "T1"));
    CafeTableRequest r = new CafeTableRequest();
    r.setColor("");
    assertNull(service.update(SHOP, "t1", r).getColor());
    assertTrue(writtenUpdate().getUpdateObject().get("$unset", Document.class).containsKey("color"));
  }

  @Test
  void aColourOutsideTheThemeIsRefused() {
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(existing("t1", "T1")));
    CafeTableRequest r = new CafeTableRequest();
    r.setColor("#ff0000");
    assertThrows(ValidationException.class, () -> service.update(SHOP, "t1", r));
  }

  @Test
  void aTableDeletedBetweenLoadAndWriteIsNotFoundNotRecreated() {
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(existing("t1", "T1")));
    when(template.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(CafeTable.class)))
        .thenReturn(null);
    assertThrows(ResourceNotFoundException.class, () -> service.regenerateQr(SHOP, "t1"));
    verify(tables, never()).save(any());
  }

  @Test
  void aMissingShopIsRefused() {
    assertThrows(com.inventory.common.exception.AuthenticationException.class, () -> service.list(null));
    assertThrows(com.inventory.common.exception.AuthenticationException.class, () -> service.create(" ", named("T1")));
  }

  @Test
  void lookAlikeNamesAreTheSameTable() {
    when(tables.existsByShopIdAndNameKey(SHOP, "t 1")).thenReturn(true);
    // non-breaking space and a full-width T both fold to "T 1" / "t1" forms
    assertThrows(ResourceExistsException.class, () -> service.create(SHOP, named("T\u00a01")));
    when(tables.existsByShopIdAndNameKey(SHOP, "t1")).thenReturn(true);
    assertThrows(ResourceExistsException.class, () -> service.create(SHOP, named("\uff34\uff11")));
  }

  @Test
  void aScannerImageNeedsARealHostAndNoSpaces() {
    for (String bad : new String[] {"https://", "https:///x.png", "https://a b.test/q.png", "ftp://x.test/q"}) {
      assertThrows(ValidationException.class,
          () -> service.saveSettings(SHOP, "u1", settingsRequest(true, null, bad)), bad);
    }
  }

  @Test
  void aTableOfAnotherShopIsNotFound() {
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.empty());
    assertThrows(ResourceNotFoundException.class, () -> service.update(SHOP, "t1", named("X")));
    assertThrows(ResourceNotFoundException.class, () -> service.delete(SHOP, "t1"));
    assertThrows(ResourceNotFoundException.class, () -> service.regenerateQr(SHOP, "t1"));
  }

  @Test
  void regeneratingIssuesADifferentToken() {
    CafeTable t = existing("t1", "T1");
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(t));
    CafeTable after = existing("t1", "T1");
    after.setQrToken("fresh-token-from-db");
    writeReturns(after);
    assertEquals("fresh-token-from-db", service.regenerateQr(SHOP, "t1").getQrToken());
    Document set = writtenUpdate().getUpdateObject().get("$set", Document.class);
    String sent = set.getString("qrToken");
    assertNotEquals("old-token", sent);
    assertTrue(sent.matches("[A-Za-z0-9_-]{22}"));
    assertEquals(2, set.size(), "token and updatedAt only");
  }

  @Test
  void deleteRefusesAHeldTable() {
    CafeTable t = existing("t1", "T1");
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(t));
    when(occupancy.holding(SHOP, "t1"))
        .thenReturn(List.of(new CafeTableOccupancy.Session(new CafeTableGroup(), null, List.of())));
    assertThrows(ValidationException.class, () -> service.delete(SHOP, "t1"));
    verify(tables, never()).delete(any(CafeTable.class));
    CafeTable after = existing("t1", "T1");
    after.setActive(false);
    writeReturns(after);
    CafeTableRequest off = new CafeTableRequest();
    off.setActive(false);
    assertFalse(service.update(SHOP, "t1", off).isActive());
  }

  @Test
  void deleteAllowsATableWithOnlyAnEmptySession() {
    CafeTable t = existing("t1", "T1");
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(t));
    CafeTableGroup group = new CafeTableGroup();
    group.setId("g1");
    group.setShopId(SHOP);
    group.setTableId("t1");
    Purchase empty = new Purchase();
    empty.setShopId(SHOP);
    empty.setCafeTableGroupId("g1");
    empty.setStatus(PurchaseStatus.CREATED);
    CafeTableGroupRepository groups = mock(CafeTableGroupRepository.class);
    PurchaseRepository purchases = mock(PurchaseRepository.class);
    when(groups.findAllById(any())).thenReturn(List.of(group));
    when(purchases.findCafeTableBillsHolding(eq(SHOP), any())).thenReturn(List.of(empty));
    new CafeTableService(
            tables,
            new CafeTableOccupancy(groups, mock(CafeTableOrderRepository.class), purchases),
            settings, shops, template, "https://app.example.com", "")
        .delete(SHOP, "t1");
    verify(tables).delete(t);
  }

  @Test
  void deleteRemovesAnIdleTable() {
    CafeTable t = existing("t1", "T1");
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(t));
    service.delete(SHOP, "t1");
    verify(tables).delete(t);
  }

  @Test
  void listIsTheShopsTablesInOrder() {
    when(tables.findByShopIdOrderBySortOrderAscNameKeyAsc(SHOP))
        .thenReturn(List.of(existing("a", "A"), existing("b", "B")));
    assertEquals(2, service.list(SHOP).size());
  }

  // ------------------------------------------------------------------ settings

  private static CafeQrSettingsRequest settingsRequest(boolean showUpi, String upiId, String img) {
    CafeQrSettingsRequest r = new CafeQrSettingsRequest();
    r.setEnabled(true);
    r.setPaymentTiming(CafePaymentTiming.PAY_FIRST);
    r.setShowUpi(showUpi);
    r.setUpiId(upiId);
    r.setUpiQrImageUrl(img);
    return r;
  }

  @Test
  void aShopThatNeverChoseHasOrderingOffAndPayLast() {
    when(settings.findById(SHOP)).thenReturn(Optional.empty());
    CafeQrSettingsResponse s = service.getSettings(SHOP);
    assertFalse(s.isEnabled());
    assertFalse(s.isShowUpi());
    assertEquals(CafePaymentTiming.PAY_LAST, s.getPaymentTiming());
  }

  @Test
  void settingsAreSavedPerShop() {
    CafeQrSettingsResponse s = service.saveSettings(SHOP, "u1", settingsRequest(true, " shop@okaxis ", null));
    assertTrue(s.isEnabled());
    assertEquals(CafePaymentTiming.PAY_FIRST, s.getPaymentTiming());
    assertEquals("shop@okaxis", s.getUpiId());
  }

  @Test
  void showingUpiNeedsAnIdOrAScannerImage() {
    assertThrows(ValidationException.class,
        () -> service.saveSettings(SHOP, "u1", settingsRequest(true, " ", null)));
  }

  @Test
  void anUpiIdMustLookLikeOne() {
    assertThrows(ValidationException.class,
        () -> service.saveSettings(SHOP, "u1", settingsRequest(true, "not an id", null)));
  }

  @Test
  void theMenuLogoMustBeThisShopsMenuPhotoAndIsKeptWhenLeftOut() {
    String mine = com.inventory.product.branding.BrandingAssetKeys.newMenuPhotoKey(SHOP, "image/png");
    CafeQrSettingsRequest r = settingsRequest(false, null, null);
    r.setLogoPhotoKey(mine);
    assertEquals(mine, service.saveSettings(SHOP, "u1", r).getLogoPhotoKey());

    CafeQrSettings saved = new CafeQrSettings();
    saved.setId(SHOP);
    saved.setLogoPhotoKey(mine);
    when(settings.findById(SHOP)).thenReturn(Optional.of(saved));
    CafeQrSettingsRequest older = settingsRequest(false, null, null);
    assertEquals(mine, service.saveSettings(SHOP, "u1", older).getLogoPhotoKey(), "left out: kept");

    CafeQrSettingsRequest removed = settingsRequest(false, null, null);
    removed.setLogoPhotoKey("");
    assertNull(service.saveSettings(SHOP, "u1", removed).getLogoPhotoKey(), "empty: removed");

    CafeQrSettingsRequest other = settingsRequest(false, null, null);
    other.setLogoPhotoKey(com.inventory.product.branding.BrandingAssetKeys.newMenuPhotoKey("shop-2", "image/png"));
    assertThrows(ValidationException.class, () -> service.saveSettings(SHOP, "u1", other));
  }

  @Test
  void anUploadedScannerMustBeThisShopsMenuPhoto() {
    CafeQrSettingsRequest r = settingsRequest(true, null, null);
    r.setUpiQrPhotoKey(com.inventory.product.branding.BrandingAssetKeys.newMenuPhotoKey(SHOP, "image/png"));
    assertEquals(r.getUpiQrPhotoKey(), service.saveSettings(SHOP, "u1", r).getUpiQrPhotoKey());
    r.setUpiQrPhotoKey(com.inventory.product.branding.BrandingAssetKeys.newMenuPhotoKey("shop-2", "image/png"));
    assertThrows(ValidationException.class, () -> service.saveSettings(SHOP, "u1", r));
  }

  @Test
  void aScannerImageMustBeHttps() {
    assertThrows(ValidationException.class,
        () -> service.saveSettings(SHOP, "u1", settingsRequest(true, null, "http://x.test/q.png")));
    assertEquals("https://x.test/q.png",
        service.saveSettings(SHOP, "u1", settingsRequest(true, null, "https://x.test/q.png"))
            .getUpiQrImageUrl());
  }

  @Test
  void upiDetailsAreKeptEvenWhileTheyAreNotShown() {
    CafeQrSettingsResponse s = service.saveSettings(SHOP, "u1", settingsRequest(false, "shop@okaxis", null));
    assertFalse(s.isShowUpi());
    assertEquals("shop@okaxis", s.getUpiId());
  }

  @Test
  void settingsDefaultToMultipleCustomers() {
    when(settings.findById(SHOP)).thenReturn(Optional.empty());
    assertTrue(service.getSettings(SHOP).isMultipleCustomersPerTable());
  }

  @Test
  void aSaveWithoutTheFieldKeepsTheStoredValue() {
    CafeQrSettings stored = new CafeQrSettings();
    stored.setMultipleCustomersPerTable(false);
    when(settings.findById(SHOP)).thenReturn(Optional.of(stored));
    CafeQrSettingsResponse s = service.saveSettings(SHOP, "u1", settingsRequest(false, null, null));
    assertFalse(s.isMultipleCustomersPerTable());
  }

  @Test
  void aSaveCanTurnItOff() {
    CafeQrSettingsRequest r = settingsRequest(false, null, null);
    r.setMultipleCustomersPerTable(false);
    assertFalse(service.saveSettings(SHOP, "u1", r).isMultipleCustomersPerTable());
  }

  // ---------------------------------------------------------------- Shop QR (cafe Shop QR)

  private static CafeTable shopQrTable() {
    CafeTable t = new CafeTable();
    t.setId("sq");
    t.setShopId(SHOP);
    t.setName(CafeTableService.SHOP_QR_NAME);
    t.setNameKey(CafeTableService.SHOP_QR_NAME_KEY);
    t.setShopQr(true);
    t.setActive(true);
    t.setQrToken("tok-sq");
    return t;
  }

  @Test
  void theShopQrIsMadeOnFirstUseWithItsOwnTokenAndFlag() {
    CafeTableResponse r = service.shopQr(SHOP);

    ArgumentCaptor<CafeTable> saved = ArgumentCaptor.forClass(CafeTable.class);
    verify(tables).save(saved.capture());
    assertTrue(saved.getValue().isShopQr());
    assertEquals(CafeTableService.SHOP_QR_NAME_KEY, saved.getValue().getNameKey());
    assertTrue(r.isShopQr());
    assertTrue(r.getOrderUrl().endsWith("/" + saved.getValue().getQrToken()));
  }

  @Test
  void theShopQrIsReadBackOnceItExists() {
    when(template.findOne(any(Query.class), eq(CafeTable.class))).thenReturn(shopQrTable());

    assertEquals("sq", service.shopQr(SHOP).getId());
    verify(tables, never()).save(any(CafeTable.class));
  }

  @Test
  void twoFirstUsesAtOnceEndWithOneShopQr() {
    when(template.findOne(any(Query.class), eq(CafeTable.class))).thenReturn(null, shopQrTable());
    when(tables.save(any(CafeTable.class))).thenThrow(new org.springframework.dao.DuplicateKeyException("dup"));

    assertEquals("sq", service.shopQr(SHOP).getId());
  }

  @Test
  void theTablesListLeavesTheShopQrOut() {
    CafeTable t1 = new CafeTable();
    t1.setId("t1");
    t1.setName("T1");
    t1.setQrToken("a");
    when(tables.findByShopIdOrderBySortOrderAscNameKeyAsc(SHOP)).thenReturn(List.of(t1, shopQrTable()));

    List<CafeTableResponse> list = service.list(SHOP);

    assertEquals(1, list.size());
    assertEquals("T1", list.get(0).getName());
  }

  @Test
  void theShopQrCannotBeRenamedOrDeletedOnlyTurnedOff() {
    when(tables.findByIdAndShopId("sq", SHOP)).thenReturn(Optional.of(shopQrTable()));

    assertThrows(ValidationException.class, () -> service.update(SHOP, "sq", named("Counter")));
    assertThrows(ValidationException.class, () -> service.delete(SHOP, "sq"));

    CafeTable off = shopQrTable();
    off.setActive(false);
    writeReturns(off);
    CafeTableRequest r = new CafeTableRequest();
    r.setActive(false);
    assertFalse(service.update(SHOP, "sq", r).isActive());
  }
}
