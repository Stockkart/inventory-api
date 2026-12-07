package com.inventory.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class CsvWriterTest {

  private static String body(CsvWriter w) {
    byte[] b = w.toBytes();
    assertThat(b[0]).isEqualTo((byte) 0xEF);
    assertThat(b[1]).isEqualTo((byte) 0xBB);
    assertThat(b[2]).isEqualTo((byte) 0xBF);
    return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
  }

  private static String cell(Object o) {
    String s = body(new CsvWriter(List.of("H")).row(o));
    return s.substring("H\r\n".length(), s.length() - 2);
  }

  @Test
  void writesBomHeaderAndCrlfAfterLastRow() {
    assertThat(body(new CsvWriter(List.of("A", "B")).row("x", 1))).isEqualTo("A,B\r\nx,1\r\n");
  }

  @Test
  void quotesCommasQuotesAndNewlines() {
    assertThat(cell("a,b")).isEqualTo("\"a,b\"");
    assertThat(cell("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
    assertThat(cell("l1\nl2")).isEqualTo("\"l1\nl2\"");
    assertThat(cell("l1\r\nl2")).isEqualTo("\"l1\r\nl2\"");
  }

  @Test
  void guardsFormulaLeadCharacters() {
    assertThat(cell("=1+1")).isEqualTo("'=1+1");
    assertThat(cell("+x")).isEqualTo("'+x");
    assertThat(cell("-x")).isEqualTo("'-x");
    assertThat(cell("@x")).isEqualTo("'@x");
    assertThat(cell("\tx")).isEqualTo("'\tx");
    assertThat(cell("\rx")).isEqualTo("\"'\rx\"");
  }

  @Test
  void guardedCellThatNeedsQuotingIsGuardedThenQuoted() {
    assertThat(cell("=a,b")).isEqualTo("\"'=a,b\"");
  }

  @Test
  void headersAreGuardedText() {
    assertThat(body(new CsvWriter(List.of("=h", "a,b")))).isEqualTo("'=h,\"a,b\"\r\n");
  }

  @Test
  void numbersAreNotGuarded() {
    assertThat(cell(new BigDecimal("-5"))).isEqualTo("-5.00");
    assertThat(cell(new BigDecimal("1.005"))).isEqualTo("1.01");
    assertThat(cell(new BigDecimal("1E+3"))).isEqualTo("1000.00");
    assertThat(cell(-7)).isEqualTo("-7");
    assertThat(cell(-7L)).isEqualTo("-7");
  }

  @Test
  void nullBooleanEnumAndOtherTypes() {
    assertThat(cell(null)).isEmpty();
    assertThat(cell(true)).isEqualTo("true");
    assertThat(cell(Thread.State.NEW)).isEqualTo("NEW");
    assertThat(cell(new StringBuilder("=x"))).isEqualTo("'=x");
  }

  @Test
  void indianPhoneExportsAsTenDigits() {
    assertThat(cell(new CsvWriter.Phone("+91 98123 45612"))).isEqualTo("9812345612");
    assertThat(cell(new CsvWriter.Phone("98123-45612"))).isEqualTo("9812345612");
  }

  @Test
  void foreignPhoneStartingWithPlusIsGuarded() {
    assertThat(cell(new CsvWriter.Phone("+44 20 7946 0958"))).isEqualTo("'+44 20 7946 0958");
  }

  @Test
  void blankPhoneIsEmpty() {
    assertThat(cell(new CsvWriter.Phone(null))).isEmpty();
    assertThat(cell(new CsvWriter.Phone("  "))).isEmpty();
  }

  @Test
  void instantIsWrittenInIst() {
    assertThat(cell(Instant.parse("2026-12-07T20:00:00Z"))).isEqualTo("08 Dec 2026 01:30");
  }

  @Test
  void localDateIsWritten() {
    assertThat(cell(LocalDate.of(2026, 1, 5))).isEqualTo("05 Jan 2026");
  }

  @Test
  void rowWithWrongCellCountIsRejected() {
    CsvWriter w = new CsvWriter(List.of("A", "B"));
    assertThatThrownBy(() -> w.row("only")).isInstanceOf(IllegalArgumentException.class);
  }
}
