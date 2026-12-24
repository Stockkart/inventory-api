package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.inventory.product.domain.model.CafeStockCount;
import com.inventory.product.domain.model.Product;
import com.inventory.product.rest.dto.response.CafeStockReportResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CafeStockReportTest {

  static CafeStockCount count(Object... productCountedLoss) {
    CafeStockCount c = new CafeStockCount();
    List<CafeStockCount.Line> lines = new ArrayList<>();
    for (int i = 0; i < productCountedLoss.length; i += 3) {
      CafeStockCount.Line l = new CafeStockCount.Line();
      l.setProductId((String) productCountedLoss[i]);
      l.setCounted((Integer) productCountedLoss[i + 1]);
      l.setLoss((Integer) productCountedLoss[i + 2]);
      lines.add(l);
    }
    c.setLines(lines);
    return c;
  }

  static Product product(String id, String name) {
    Product p = new Product();
    p.setId(id);
    p.setName(name);
    p.setBaseUnit("GMS");
    return p;
  }

  @Test
  void rowsCombineEveryFigurePerIngredient() {
    CafeStockCount opening = count("potato", 5000, 0);
    CafeStockCount middle = count("potato", 4000, 300);
    CafeStockCount closing = count("potato", 2000, -100);

    List<CafeStockReportResponse.Line> rows = CafeStockReport.rows(opening, List.of(middle, closing),
        Map.of("potato", product("potato", "Potato")),
        Map.of("potato", 10000), Map.of("potato", 12000), Map.of("potato", 700));

    CafeStockReportResponse.Line potato = rows.get(0);
    assertEquals("Potato", potato.getName());
    assertEquals(5000, potato.getOpeningCounted());
    assertEquals(2000, potato.getClosingCounted());
    assertEquals(10000, potato.getReceived());
    assertEquals(12000, potato.getRecipeEstimate());
    assertEquals(700, potato.getThrownAway());
    assertEquals(200, potato.getLoss()); // the count in between is not lost
  }

  @Test
  void anIngredientOnlyOnOneCountStillGetsARow() {
    List<CafeStockReportResponse.Line> rows = CafeStockReport.rows(count("milk", 3000, 0),
        List.of(count("potato", 100, 50)),
        Map.of("potato", product("potato", "Potato"), "milk", product("milk", "Milk")),
        Map.of(), Map.of("milk", 400), Map.of());

    assertEquals(List.of("Milk", "Potato"), rows.stream().map(CafeStockReportResponse.Line::getName).toList());
    assertEquals(3000, rows.get(0).getOpeningCounted());
    assertNull(rows.get(0).getClosingCounted());
    assertEquals(400, rows.get(0).getRecipeEstimate());
    assertNull(rows.get(1).getOpeningCounted());
    assertEquals(50, rows.get(1).getLoss());
  }
}
