package com.inventory.product.rest.dto.response;

import java.util.List;

/**
 * Who can be picked as a table's captain (cafe-dine-in-ux I6): the shop's active employees and its
 * logins, one entry per name, and the names the shop used most recently, newest first. Any other
 * name can still be typed.
 *
 * @param people sorted by name; a name that is both an employee's and a login's is one {@code
 *     EMPLOYEE} entry
 * @param recent at most {@link #RECENT} names captains had on this shop's tables in the last week,
 *     newest first; they may be typed names that are on neither list
 */
public record CafeCaptainChoices(List<Person> people, List<String> recent) {

  public static final int RECENT = 5;

  public enum Kind {
    EMPLOYEE,
    LOGIN
  }

  public record Person(String name, Kind kind) {}
}
