package com.inventory.taxation.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inventory.taxation.rest.dto.HsnGstRatesResponse;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

class HsnGstRateServiceTest {

  private static final HsnSacCatalog CATALOG = new HsnSacCatalog(Map.of(
      "3306", "PREPARATIONS FOR ORAL OR DENTAL HYGIENE",
      "30049099", "OTHERS"));

  private static BigDecimal bd(String v) {
    return new BigDecimal(v);
  }

  @Test
  void offersEveryRateTheHsnAllowsSplitIntoHalves() {
    HsnGstRateService service = new HsnGstRateService(
        new HsnGstRateMaster(new ObjectMapper(), new DefaultResourceLoader()), CATALOG);

    HsnGstRatesResponse out = service.ratesFor("33061020");

    assertEquals("3306", out.getMatchedHsn());
    assertEquals(2, out.getRates().size());
    HsnGstRatesResponse.Option five = out.getRates().get(0);
    assertEquals(0, bd("5").compareTo(five.getGstRate()));
    assertEquals(0, bd("2.5").compareTo(five.getCgst()));
    assertEquals(0, bd("2.5").compareTo(five.getSgst()));
    assertEquals(0, bd("18").compareTo(out.getRates().get(1).getGstRate()));
    assertTrue(out.getRef().contains("9/2025 Sch I S.No 246"));
  }

  @Test
  void aQuarterPercentSplitsWithoutRounding() {
    HsnGstRateService service = new HsnGstRateService(new HsnGstRateMaster(Map.of(
        "7102", new HsnGstRateMaster.Entry("7102", List.of(bd("0.25")), "verified", "Sch V"))), CATALOG);

    HsnGstRatesResponse.Option option = service.ratesFor("71021000").getRates().get(0);

    assertEquals(0, bd("0.125").compareTo(option.getCgst()));
  }

  @Test
  void anHsnNotOnFileOffersNothing() {
    HsnGstRateService service = new HsnGstRateService(new HsnGstRateMaster(Map.of(
        "3401", new HsnGstRateMaster.Entry("3401", List.of(bd("18")), "unchecked", ""))), CATALOG);

    HsnGstRatesResponse out = service.ratesFor("99999999");
    assertTrue(out.getRates().isEmpty());
    assertNull(out.getMatchedHsn());
    assertTrue(service.ratesFor("34011110").getRates().isEmpty());
  }

  @Test
  void aCodeInTheGstListIsKnownWithItsOwnDescription() {
    HsnGstRateService service = new HsnGstRateService(new HsnGstRateMaster(Map.of()), CATALOG);

    HsnGstRatesResponse out = service.ratesFor("30049099");

    assertTrue(out.isKnown());
    assertEquals("OTHERS", out.getDescription());
    assertTrue(out.getRates().isEmpty());
  }

  @Test
  void aCodeNotInTheGstListIsUnknownWithNoDescriptionEvenWhenItsParentIsListed() {
    HsnGstRateService service = new HsnGstRateService(new HsnGstRateMaster(new ObjectMapper(),
        new DefaultResourceLoader()), CATALOG);

    HsnGstRatesResponse out = service.ratesFor("33061020");

    assertFalse(out.isKnown());
    assertNull(out.getDescription());
    assertEquals("3306", out.getMatchedHsn());
    assertFalse(service.ratesFor("").isKnown());
  }

  @Test
  void knownReadsTheDigitsOfTheCodeAsAsked() {
    HsnGstRateService service = new HsnGstRateService(new HsnGstRateMaster(Map.of()), CATALOG);

    HsnGstRatesResponse out = service.ratesFor("3004.90.99");

    assertTrue(out.isKnown());
    assertEquals("3004.90.99", out.getHsn());
    assertEquals("OTHERS", out.getDescription());
  }
}
