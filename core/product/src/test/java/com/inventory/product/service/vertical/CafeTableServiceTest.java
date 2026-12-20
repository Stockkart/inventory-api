package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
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
import com.inventory.product.domain.model.CafeTableGroupStatus;
import com.inventory.product.domain.repository.CafeQrSettingsRepository;
import com.inventory.product.domain.repository.CafeTableGroupRepository;
import com.inventory.product.domain.repository.CafeTableRepository;
import com.inventory.product.rest.dto.request.CafeQrSettingsRequest;
import com.inventory.product.rest.dto.request.CafeTableRequest;
import com.inventory.product.rest.dto.response.CafeQrSettingsResponse;
import com.inventory.product.rest.dto.response.CafeTableResponse;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CafeTableServiceTest {

  private static final String SHOP = "shop-1";

  private CafeTableRepository tables;
  private CafeTableGroupRepository groups;
  private CafeQrSettingsRepository settings;
  private CafeTableService service;

  @BeforeEach
  void setUp() {
    tables = mock(CafeTableRepository.class);
    groups = mock(CafeTableGroupRepository.class);
    settings = mock(CafeQrSettingsRepository.class);
    when(tables.save(any(CafeTable.class))).thenAnswer(i -> {
      CafeTable t = i.getArgument(0);
      if (t.getId() == null) {
        t.setId("t-" + System.nanoTime());
      }
      return t;
    });
    when(settings.save(any(CafeQrSettings.class))).thenAnswer(i -> i.getArgument(0));
    service = new CafeTableService(tables, groups, settings);
  }

  private static CafeTableRequest named(String name) {
    CafeTableRequest r = new CafeTableRequest();
    r.setName(name);
    return r;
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
    CafeTableResponse renamed = service.update(SHOP, "t1", named("Window"));
    assertEquals("Window", renamed.getName());
    assertEquals("old-token", renamed.getQrToken());
  }

  @Test
  void aTableCanBeDisabledAndOtherFieldsStayWhenNotSent() {
    CafeTable t = existing("t1", "T1");
    t.setSortOrder(4);
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(t));
    CafeTableRequest r = new CafeTableRequest();
    r.setActive(false);
    CafeTableResponse out = service.update(SHOP, "t1", r);
    assertFalse(out.isActive());
    assertEquals("T1", out.getName());
    assertEquals(4, out.getSortOrder());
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
    String fresh = service.regenerateQr(SHOP, "t1").getQrToken();
    assertNotEquals("old-token", fresh);
    assertEquals(22, fresh.length());
  }

  @Test
  void deleteIsRefusedWhileAGroupIsOpenButDisableStaysAllowed() {
    CafeTable t = existing("t1", "T1");
    when(tables.findByIdAndShopId("t1", SHOP)).thenReturn(Optional.of(t));
    when(groups.existsByShopIdAndTableIdAndStatus(SHOP, "t1", CafeTableGroupStatus.OPEN))
        .thenReturn(true);
    assertThrows(ValidationException.class, () -> service.delete(SHOP, "t1"));
    verify(tables, never()).delete(any(CafeTable.class));
    CafeTableRequest off = new CafeTableRequest();
    off.setActive(false);
    assertFalse(service.update(SHOP, "t1", off).isActive());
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
}
