package com.inventory.common.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Builds an RFC 4180 CSV for the admin audit exports: UTF-8 with a BOM (so Excel opens it
 * correctly), CRLF line endings after every line, and a guard against spreadsheet formula injection
 * on text cells.
 *
 * <p>Cell rules: {@code String} and any unknown type are text (guarded); {@code BigDecimal} is
 * plain 2 dp; other {@code Number}s and {@code Boolean}s are written as-is; enums as their name;
 * {@code Instant} in IST; {@code LocalDate}; {@code null} is empty; {@link Phone} is the 10 Indian
 * digits when {@link PhoneNumbers#normalise} accepts it, otherwise guarded text.
 */
public final class CsvWriter {

  /** Wrapper for phone columns. */
  public record Phone(String raw) {}

  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
  private static final DateTimeFormatter DATE_TIME =
      DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm", Locale.ENGLISH).withZone(IST);
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);
  private static final String CRLF = "\r\n";
  private static final String BOM = "﻿";

  private final int columns;
  private final StringBuilder out = new StringBuilder(BOM);

  public CsvWriter(List<String> headers) {
    this.columns = headers.size();
    append(new ArrayList<Object>(headers));
  }

  public CsvWriter row(Object... cells) {
    if (cells.length != columns) {
      throw new IllegalArgumentException(
          "Expected " + columns + " cells but got " + cells.length);
    }
    List<Object> list = new ArrayList<>(cells.length);
    for (Object c : cells) {
      list.add(c);
    }
    append(list);
    return this;
  }

  public byte[] toBytes() {
    return out.toString().getBytes(StandardCharsets.UTF_8);
  }

  private void append(List<Object> cells) {
    for (int i = 0; i < cells.size(); i++) {
      if (i > 0) {
        out.append(',');
      }
      out.append(render(cells.get(i)));
    }
    out.append(CRLF);
  }

  private static String render(Object cell) {
    if (cell == null) {
      return "";
    }
    if (cell instanceof BigDecimal d) {
      return d.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
    if (cell instanceof Number || cell instanceof Boolean) {
      return cell.toString();
    }
    if (cell instanceof Enum<?> e) {
      return text(e.name());
    }
    if (cell instanceof Instant i) {
      return DATE_TIME.format(i);
    }
    if (cell instanceof LocalDate d) {
      return DATE.format(d);
    }
    if (cell instanceof Phone p) {
      return phone(p.raw());
    }
    return text(cell.toString());
  }

  private static String phone(String raw) {
    if (raw == null || raw.isBlank()) {
      return "";
    }
    Optional<String> digits = PhoneNumbers.normalise(raw);
    return digits.isPresent() ? digits.get() : text(raw);
  }

  /** Guards formula lead characters, then applies RFC 4180 quoting. */
  private static String text(String value) {
    String s = value;
    if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) {
      s = "'" + s;
    }
    if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\r') >= 0 || s.indexOf('\n') >= 0) {
      s = '"' + s.replace("\"", "\"\"") + '"';
    }
    return s;
  }
}
