package com.inventory.pluginengine.menu;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The variant part of a menu {@code sellableRef}: an optional portion followed by the extras a
 * guest or cashier picked.
 *
 * <pre>variant := portion? ( "~" groupId "=" optionId )*</pre>
 *
 * A dish without portions is {@code menu:x@~crust=thin}. The portion is opaque (whatever {@link
 * MenuRates} stored, up to the first {@code ~}). Choices are sorted by (groupId, optionId) with
 * plain code-unit comparison and may not repeat, so one set of choices has exactly one ref and
 * the same dish never lands on two lines.
 */
public record MenuChoices(String portion, List<Choice> choices) {

  private static final Comparator<Choice> ORDER =
      Comparator.comparing(Choice::groupId).thenComparing(Choice::optionId);

  public record Choice(String groupId, String optionId) {}

  public MenuChoices {
    choices = choices == null ? List.of() : List.copyOf(choices);
  }

  /** A null or blank variant is no portion and no choices; anything malformed is refused. */
  public static MenuChoices parse(String variant) {
    if (variant == null || variant.isEmpty()) {
      return new MenuChoices(null, List.of());
    }
    if (variant.indexOf('@') >= 0 || variant.indexOf(',') >= 0) {
      throw new IllegalArgumentException("A menu reference cannot contain '@' or ','");
    }
    String[] parts = variant.split("~", -1);
    String portion = parts[0].isEmpty() ? null : parts[0];
    List<Choice> choices = new ArrayList<>();
    for (int i = 1; i < parts.length; i++) {
      String[] pair = parts[i].split("=", -1);
      if (pair.length != 2) {
        throw new IllegalArgumentException("A choice must be group=option");
      }
      Choice choice = new Choice(requireId(pair[0]), requireId(pair[1]));
      if (!choices.isEmpty() && ORDER.compare(choices.get(choices.size() - 1), choice) >= 0) {
        throw new IllegalArgumentException("Choices must be sorted and not repeated");
      }
      choices.add(choice);
    }
    if (portion != null && portion.isBlank()) {
      throw new IllegalArgumentException("The portion cannot be blank");
    }
    return new MenuChoices(portion, choices);
  }

  public boolean hasChoices() {
    return !choices.isEmpty();
  }

  /** The variant text, choices sorted; null when there is neither a portion nor a choice. */
  public String encode() {
    if (portion == null && choices.isEmpty()) {
      return null;
    }
    StringBuilder out = new StringBuilder(portion == null ? "" : portion);
    choices.stream()
        .sorted(ORDER)
        .forEach(
            c ->
                out.append('~').append(requireId(c.groupId())).append('=').append(requireId(c.optionId())));
    return out.toString();
  }

  /** True when the id may ride in a ref: not blank, and none of whitespace, {@code @ , ~ =}. */
  public static boolean isValidId(String id) {
    if (id == null || id.isBlank()) {
      return false;
    }
    for (int i = 0; i < id.length(); i++) {
      char c = id.charAt(i);
      if (Character.isWhitespace(c) || c == '@' || c == ',' || c == '~' || c == '=') {
        return false;
      }
    }
    return true;
  }

  private static String requireId(String id) {
    if (!isValidId(id)) {
      throw new IllegalArgumentException("A group or option id is blank or has a character that is not allowed");
    }
    return id;
  }
}
