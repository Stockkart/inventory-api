package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.api.PayslipLook;
import com.inventory.hr.domain.model.PayslipTemplate;
import com.inventory.hr.domain.model.enums.PayslipAccent;
import com.inventory.hr.domain.model.enums.PayslipLayout;
import org.junit.jupiter.api.Test;

/** The template's defaults are today's payslip (payslip-template T1, P5, P7). */
class PayslipTemplatesTest {

  @Test
  void nothingStoredOrEverythingNullIsTodaysPayslip() {
    assertEquals(PayslipLook.DEFAULT, PayslipTemplates.look(null, null));
    assertEquals(PayslipLook.DEFAULT, PayslipTemplates.look(new PayslipTemplate(), null));
    PayslipTemplate emptySections = new PayslipTemplate();
    emptySections.setSections(new PayslipTemplate.Sections());
    assertEquals(PayslipLook.DEFAULT, PayslipTemplates.look(emptySections, null));
  }

  @Test
  void theDefaultsAreFilledIn() {
    PayslipTemplate t = PayslipTemplates.withDefaults(null);

    assertEquals(PayslipLayout.STANDARD, t.getLayout());
    assertEquals(PayslipAccent.GREY, t.getAccent());
    assertFalse(t.getShowLogo());
    assertFalse(t.getShowSignature());
    assertEquals("Payslip", t.getTitle());
    assertNull(t.getHeaderNote());
    assertNull(t.getFooterNote());
    PayslipTemplate.Sections s = t.getSections();
    assertTrue(s.getShopAddress() && s.getDesignation() && s.getStatutoryIds()
        && s.getDayCounts() && s.getEmployerContributions() && s.getAdvanceBalance()
        && s.getAmountInWords() && s.getPaymentNote());
    assertFalse(s.getJoinDate());
    assertFalse(s.getBankAccount());
  }

  @Test
  void textsAreTrimmedAndBlankOnesLeftOut() {
    PayslipTemplate in = new PayslipTemplate();
    in.setTitle("   ");
    in.setHeaderNote("  Confidential ");
    in.setFooterNote("\n");

    PayslipTemplate stored = PayslipTemplates.normalised(in);

    assertNull(stored.getTitle());
    assertEquals("Confidential", stored.getHeaderNote());
    assertNull(stored.getFooterNote());
    assertEquals("Payslip", PayslipTemplates.withDefaults(stored).getTitle());
    assertEquals("   ", in.getTitle(), "the sent template is not changed");
  }

  @Test
  void theWatermarkNeverReachesAPayslipAndEachPictureFollowsItsSwitch() {
    InvoiceBrandingView.Image logo = new InvoiceBrandingView.Image("data:image/png;base64,A", 1, 1);
    InvoiceBrandingView.Image sign = new InvoiceBrandingView.Image("data:image/png;base64,B", 1, 1);
    InvoiceBrandingView.Image mark = new InvoiceBrandingView.Image("data:image/png;base64,C", 1, 1);
    InvoiceBrandingView view = new InvoiceBrandingView(logo, "CENTER", "SMALL", sign, "LARGE", mark);
    PayslipTemplate t = new PayslipTemplate();
    t.setShowSignature(true);

    PayslipLook look = PayslipTemplates.look(t, view);

    assertNull(look.logo());
    assertNull(look.logoPosition());
    assertEquals(sign, look.signature());
    assertEquals("LARGE", look.signatureSize());
    assertTrue(PayslipTemplates.wantsPictures(t));
    assertFalse(PayslipTemplates.wantsPictures(new PayslipTemplate()));
  }

  @Test
  void everyColourButGreyIsAFixedHexValue() {
    assertNull(PayslipAccent.GREY.hex());
    for (PayslipAccent a : PayslipAccent.values()) {
      if (a != PayslipAccent.GREY) {
        assertTrue(a.hex().matches("#[0-9A-F]{6}"), a.name());
      }
    }
  }
}
