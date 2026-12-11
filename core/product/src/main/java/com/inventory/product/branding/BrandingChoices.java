package com.inventory.product.branding;

import com.inventory.common.exception.ValidationException;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * How each invoice image is shown: the allowed values, the defaults used when an image is first
 * uploaded, and the reading of a value from a request or from the database. Values are stored as
 * the upper-case enum name.
 */
public final class BrandingChoices {

  /** Where the logo sits in the bill header. */
  public enum Position {
    LEFT,
    CENTER,
    RIGHT
  }

  /** How large the logo or signature is printed. */
  public enum Size {
    SMALL,
    MEDIUM,
    LARGE
  }

  /** How the watermark lies on the page. */
  public enum Placement {
    CENTER,
    DIAGONAL
  }

  /** How faint the watermark is. */
  public enum Fade {
    LIGHT,
    MEDIUM,
    STRONG
  }

  public static final Position DEFAULT_LOGO_POSITION = Position.LEFT;
  public static final Size DEFAULT_LOGO_SIZE = Size.MEDIUM;
  public static final Size DEFAULT_SIGNATURE_SIZE = Size.MEDIUM;
  public static final Placement DEFAULT_WATERMARK_PLACEMENT = Placement.CENTER;
  public static final Fade DEFAULT_WATERMARK_FADE = Fade.LIGHT;

  private BrandingChoices() {}

  /**
   * Reads a choice sent by a client.
   *
   * @param value the value sent; {@code null} means "leave as is"
   * @param label what the choice is called in the message, e.g. {@code "Logo position"}
   * @return the stored form (upper-case name), or {@code null} for {@code null}
   * @throws ValidationException when the value is not one of the allowed ones
   */
  public static <E extends Enum<E>> String parse(Class<E> type, String value, String label) {
    if (value == null) {
      return null;
    }
    String wanted = value.trim();
    for (E constant : type.getEnumConstants()) {
      if (constant.name().equalsIgnoreCase(wanted)) {
        return constant.name();
      }
    }
    throw new ValidationException(
        label
            + " must be one of "
            + Arrays.stream(type.getEnumConstants()).map(Enum::name).collect(Collectors.joining(", ")));
  }

  /** A stored value when it is still an allowed one, else the default. */
  public static <E extends Enum<E>> String storedOrDefault(Class<E> type, String stored, E fallback) {
    if (stored != null) {
      for (E constant : type.getEnumConstants()) {
        if (constant.name().equals(stored)) {
          return stored;
        }
      }
    }
    return fallback.name();
  }
}
