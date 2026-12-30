package com.inventory.hr.service;

import com.inventory.documentservice.api.InvoiceBrandingView;
import com.inventory.documentservice.api.PayslipLook;
import com.inventory.hr.domain.model.PayslipTemplate;
import com.inventory.hr.domain.model.enums.PayslipAccent;
import com.inventory.hr.domain.model.enums.PayslipLayout;

/**
 * The shop's payslip template (payslip-template T1, T3): how it is stored, read with its
 * defaults, and turned into the renderer's {@link PayslipLook}. Every default is today's payslip.
 */
public final class PayslipTemplates {

  public static final String DEFAULT_TITLE = "Payslip";

  private PayslipTemplates() {}

  /**
   * What is stored from a change: texts trimmed, a blank text left out (a blank title prints
   * "Payslip"). The sent object is not changed.
   */
  public static PayslipTemplate normalised(PayslipTemplate in) {
    PayslipTemplate.Sections s = in.getSections();
    return new PayslipTemplate(in.getLayout(), in.getAccent(), in.getShowLogo(),
        in.getShowSignature(),
        s == null ? null : new PayslipTemplate.Sections(s.getShopAddress(), s.getDesignation(),
            s.getJoinDate(), s.getBankAccount(), s.getStatutoryIds(), s.getDayCounts(),
            s.getEmployerContributions(), s.getAdvanceBalance(), s.getAmountInWords(),
            s.getPaymentNote()),
        trimmed(in.getTitle()), trimmed(in.getHeaderNote()), trimmed(in.getFooterNote()));
  }

  /** Every null replaced by its default; the notes stay null when there are none. */
  public static PayslipTemplate withDefaults(PayslipTemplate stored) {
    PayslipTemplate t = stored != null ? stored : new PayslipTemplate();
    PayslipTemplate.Sections s = t.getSections() != null ? t.getSections()
        : new PayslipTemplate.Sections();
    return new PayslipTemplate(
        t.getLayout() != null ? t.getLayout() : PayslipLayout.STANDARD,
        t.getAccent() != null ? t.getAccent() : PayslipAccent.GREY,
        Boolean.TRUE.equals(t.getShowLogo()),
        Boolean.TRUE.equals(t.getShowSignature()),
        new PayslipTemplate.Sections(
            shown(s.getShopAddress()), shown(s.getDesignation()),
            Boolean.TRUE.equals(s.getJoinDate()), Boolean.TRUE.equals(s.getBankAccount()),
            shown(s.getStatutoryIds()), shown(s.getDayCounts()),
            shown(s.getEmployerContributions()), shown(s.getAdvanceBalance()),
            shown(s.getAmountInWords()), shown(s.getPaymentNote())),
        trimmed(t.getTitle()) != null ? trimmed(t.getTitle()) : DEFAULT_TITLE,
        trimmed(t.getHeaderNote()),
        trimmed(t.getFooterNote()));
  }

  /** Whether the template asks for the bill's pictures, so they are loaded only then. */
  public static boolean wantsPictures(PayslipTemplate stored) {
    return stored != null && (Boolean.TRUE.equals(stored.getShowLogo())
        || Boolean.TRUE.equals(stored.getShowSignature()));
  }

  /**
   * The renderer's look. Only the logo and the signature of the bill's pictures are kept, each
   * only when its switch is on; the watermark never prints on a payslip (P2).
   *
   * @param pictures the bill's A4 pictures, or {@code null} (none, or not loadable now)
   */
  public static PayslipLook look(PayslipTemplate stored, InvoiceBrandingView pictures) {
    PayslipTemplate t = withDefaults(stored);
    PayslipTemplate.Sections s = t.getSections();
    InvoiceBrandingView.Image logo = t.getShowLogo() && pictures != null ? pictures.logo() : null;
    InvoiceBrandingView.Image signature =
        t.getShowSignature() && pictures != null ? pictures.signature() : null;
    return new PayslipLook(
        t.getLayout().name(),
        t.getAccent().hex(),
        new PayslipLook.Sections(s.getShopAddress(), s.getDesignation(), s.getJoinDate(),
            s.getBankAccount(), s.getStatutoryIds(), s.getDayCounts(),
            s.getEmployerContributions(), s.getAdvanceBalance(), s.getAmountInWords(),
            s.getPaymentNote()),
        t.getTitle(),
        t.getHeaderNote(),
        t.getFooterNote(),
        logo,
        logo != null ? pictures.logoPosition() : null,
        logo != null ? pictures.logoSize() : null,
        signature,
        signature != null ? pictures.signatureSize() : null);
  }

  private static boolean shown(Boolean value) {
    return !Boolean.FALSE.equals(value);
  }

  private static String trimmed(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
