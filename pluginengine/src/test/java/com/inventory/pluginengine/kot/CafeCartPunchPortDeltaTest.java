package com.inventory.pluginengine.kot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.pluginengine.kot.CafeCartPunchPort.Delta;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CafeCartPunchPortDeltaTest {

  /** A stored extra with no name reads back as null; it must not stop the whole table's KOT. */
  @Test
  void aNamelessExtraIsDroppedRatherThanFailingThePunch() {
    List<String> stored = new ArrayList<>(Arrays.asList("Thin crust", null, "Paneer"));

    Delta delta = new Delta("menu:m1", "Pizza", "KITCHEN", null, 1, stored, null);

    assertEquals(List.of("Thin crust", "Paneer"), delta.extras());
  }
}
