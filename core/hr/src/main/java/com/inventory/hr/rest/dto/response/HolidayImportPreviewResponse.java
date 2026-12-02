package com.inventory.hr.rest.dto.response;

import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** What an uploaded holiday file would add (hr-improvements R1.3); nothing is saved yet. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class HolidayImportPreviewResponse {

  /** Every non-empty row of the file, in file order. */
  private List<Row> rows = new ArrayList<>();

  /** NEW = will be added; EXISTS = already a holiday, skipped; PROBLEM = see {@code problem}. */
  public enum Status {
    NEW,
    EXISTS,
    PROBLEM
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Row {
    /** Row number as Excel shows it (header = 1). */
    private int row;
    /** yyyy-MM-dd; null when the date could not be read. */
    private String date;
    private String name;
    private Status status;
    /** Plain-English reason; null unless PROBLEM. */
    private String problem;
  }
}
