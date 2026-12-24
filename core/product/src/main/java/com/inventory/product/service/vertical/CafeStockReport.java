package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeStockCount;
import com.inventory.product.domain.model.Product;
import com.inventory.product.rest.dto.response.CafeStockReportResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure: the stock report's rows from the counts and the window's sums (whole base units). */
final class CafeStockReport {

  private CafeStockReport() {}

  /**
   * One row per ingredient on the opening count or any later count up to the closing one (the
   * last of {@code later}). Loss sums every count in {@code later}, so a count in between is kept.
   */
  static List<CafeStockReportResponse.Line> rows(CafeStockCount opening, List<CafeStockCount> later,
      Map<String, Product> products, Map<String, Integer> received, Map<String, Integer> recipe,
      Map<String, Integer> thrownAway) {
    Map<String, Integer> openingCounted = counted(opening);
    Map<String, Integer> closingCounted = later.isEmpty() ? Map.of() : counted(later.get(later.size() - 1));
    Map<String, Integer> loss = new HashMap<>();
    later.forEach(c -> lines(c).forEach(l -> loss.merge(l.getProductId(), l.getLoss(), Integer::sum)));
    List<CafeStockReportResponse.Line> rows = new ArrayList<>();
    for (String id : productIds(opening, later)) {
      Product p = products.get(id);
      CafeStockReportResponse.Line row = new CafeStockReportResponse.Line();
      row.setProductId(id);
      row.setName(p == null ? null : p.getName());
      row.setBaseUnit(p == null ? null : p.getBaseUnit());
      row.setOpeningCounted(openingCounted.get(id));
      row.setClosingCounted(closingCounted.get(id));
      row.setReceived(received.getOrDefault(id, 0));
      row.setRecipeEstimate(recipe.getOrDefault(id, 0));
      row.setThrownAway(thrownAway.getOrDefault(id, 0));
      row.setLoss(loss.getOrDefault(id, 0));
      rows.add(row);
    }
    rows.sort(Comparator.comparing(CafeStockReportResponse.Line::getName,
        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
    return rows;
  }

  static Set<String> productIds(CafeStockCount opening, List<CafeStockCount> later) {
    Set<String> ids = new LinkedHashSet<>();
    lines(opening).forEach(l -> ids.add(l.getProductId()));
    later.forEach(c -> lines(c).forEach(l -> ids.add(l.getProductId())));
    return ids;
  }

  private static Map<String, Integer> counted(CafeStockCount count) {
    Map<String, Integer> out = new HashMap<>();
    lines(count).forEach(l -> out.put(l.getProductId(), l.getCounted()));
    return out;
  }

  private static List<CafeStockCount.Line> lines(CafeStockCount count) {
    return count == null || count.getLines() == null ? List.of() : count.getLines();
  }
}
