package com.inventory.loyalty.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.EntitlementException;
import com.inventory.plan.api.Entitlements;
import com.inventory.common.exception.ValidationException;
import com.inventory.loyalty.domain.model.LoyaltySettings;
import com.inventory.loyalty.domain.repository.LoyaltySettingsRepository;
import com.inventory.loyalty.rest.dto.request.UpdateLoyaltySettingsRequest;
import com.inventory.user.api.ShopPermissions;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LoyaltySettingsServiceTest {

  @Mock private LoyaltySettingsRepository repository;
  @Mock private ShopPermissions permissions;
  @Mock private Entitlements entitlements;
  @InjectMocks private LoyaltySettingsService service;

  @Test
  void aShopWhosePlanLacksLoyaltyIsToldItIsNotAvailable() {
    when(repository.findById("shop-1")).thenReturn(Optional.empty());
    doThrow(mock(EntitlementException.class)).when(entitlements).requireFeature("shop-1", PlanFeature.CRM_LOYALTY);

    assertFalse(service.get("shop-1").isAvailable());
  }

  @Test
  void aShopWithTheFeatureSeesItAvailable() {
    when(repository.findById("shop-1")).thenReturn(Optional.empty());

    assertTrue(service.get("shop-1").isAvailable());
  }

  private static UpdateLoyaltySettingsRequest change(Boolean enabled) {
    UpdateLoyaltySettingsRequest r = new UpdateLoyaltySettingsRequest();
    r.setEnabled(enabled);
    return r;
  }

  @Test
  void switchingOffKeepsTheRules() {
    LoyaltySettings saved = new LoyaltySettings();
    saved.setEarnPoints(2);
    when(permissions.hasOwnerAccess("shop-1", "owner")).thenReturn(true);
    when(repository.findById("shop-1")).thenReturn(Optional.of(saved));

    assertEquals(2, service.update("shop-1", "owner", change(false)).getEarnPoints());
  }

  @Test
  void aRuleThatMakesNoSenseIsRefused() {
    when(permissions.hasOwnerAccess("shop-1", "owner")).thenReturn(true);
    UpdateLoyaltySettingsRequest r = change(true);
    r.setEarnPerAmount(java.math.BigDecimal.ZERO);

    assertThrows(ValidationException.class, () -> service.update("shop-1", "owner", r));
  }

  @Test
  void aShopWithNoRecordHasLoyaltyOff() {
    when(repository.findById("shop-1")).thenReturn(Optional.empty());

    assertFalse(service.enabled("shop-1"));
  }

  @Test
  void onlyTheOwnerChangesTheSwitch() {
    when(permissions.hasOwnerAccess("shop-1", "staff")).thenReturn(false);

    assertThrows(BaseException.class, () -> service.update("shop-1", "staff", change(true)));
    verify(repository, never()).save(any());
  }

  @Test
  void theSwitchMustBeSent() {
    when(permissions.hasOwnerAccess("shop-1", "owner")).thenReturn(true);

    assertThrows(ValidationException.class, () -> service.update("shop-1", "owner", change(null)));
  }

  @Test
  void theOwnersChangeIsSavedWithWhoAndWhen() {
    when(permissions.hasOwnerAccess("shop-1", "owner")).thenReturn(true);

    assertEquals(true, service.update("shop-1", "owner", change(true)).isEnabled());

    ArgumentCaptor<LoyaltySettings> saved = ArgumentCaptor.forClass(LoyaltySettings.class);
    verify(repository).save(saved.capture());
    assertEquals("shop-1", saved.getValue().getShopId());
    assertEquals("owner", saved.getValue().getUpdatedBy());
    assertNotNull(saved.getValue().getUpdatedAt());
  }
}
