package com.inventory.product.service.vertical;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.CafeRecipe;
import com.inventory.product.domain.model.CafeRecipeSuggestionMark;
import com.inventory.product.domain.model.CafeStockCount;
import com.inventory.product.domain.model.Product;
import com.inventory.product.rest.dto.request.CafeRecipeSuggestionActionRequest;
import com.inventory.product.rest.dto.request.SaveCafeRecipeRequest;
import com.inventory.product.rest.dto.response.CafeRecipeResponse;
import com.inventory.product.rest.dto.response.CafeRecipeSuggestionsResponse;
import com.inventory.product.rest.dto.response.CafeRecipeSuggestionsResponse.Line;
import com.inventory.product.rest.dto.response.CafeRecipeSuggestionsResponse.Suggestion;
import com.inventory.product.service.PurchaseSuggestionMath;
import com.inventory.product.service.vertical.CafeRecipeSuggestionReads.Figures;
import com.inventory.product.service.vertical.CafeRecipeTargets.Target;
import com.inventory.product.service.vertical.RecipeSuggestions.Window;
import com.inventory.user.api.ShopPermissions;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Recipe amount suggestions (spec Part 5), for the owner, a manager or an admin only. Per
 * ingredient, between its two latest counts of the last 90 days: real use against what the
 * recipes asked for ({@link RecipeSuggestions}). Nothing changes on its own: the owner accepts or
 * ignores each recipe line, and an accept writes that one recipe through {@link CafeRecipeService}.
 */
@Slf4j
@Service
public class CafeRecipeSuggestionService {

  private final CafeRecipeSuggestionReads reads;
  private final CafeRecipeService recipeService;
  private final ShopPermissions permissions;

  public CafeRecipeSuggestionService(
      CafeRecipeSuggestionReads reads, CafeRecipeService recipeService, ShopPermissions permissions) {
    this.reads = reads;
    this.recipeService = recipeService;
    this.permissions = permissions;
  }

  public CafeRecipeSuggestionsResponse list(String shopId, String userId) {
    requireManager(shopId, userId);
    CafeRecipeSuggestionsResponse out = new CafeRecipeSuggestionsResponse();
    out.setSuggestions(build(shopId, Instant.now()));
    return out;
  }

  /** Writes the suggested amount into that one recipe line, after checking it is still suggested. */
  public CafeRecipeResponse accept(String shopId, String userId, CafeRecipeSuggestionActionRequest request) {
    requireManager(shopId, userId);
    CafeRecipeSuggestionActionRequest r = checked(request);
    Line line = build(shopId, Instant.now()).stream()
        .filter(s -> s.getClosingCountId().equals(r.getCountId()) && s.getProductId().equals(r.getProductId()))
        .flatMap(s -> s.getLines().stream())
        .filter(l -> l.getTarget().equals(r.getTarget()))
        .findFirst()
        .orElseThrow(() -> new ValidationException("This suggestion is no longer shown. Reload the suggestions."));
    CafeRecipe recipe = reads.recipe(shopId, r.getTarget());
    if (recipe == null || recipe.getLines() == null) {
      throw new ValidationException("This recipe was removed. Reload the suggestions.");
    }
    SaveCafeRecipeRequest save = new SaveCafeRecipeRequest();
    save.setTarget(r.getTarget());
    save.setNoIngredients(false);
    List<SaveCafeRecipeRequest.Line> lines = new ArrayList<>();
    for (CafeRecipe.Line l : recipe.getLines()) {
      SaveCafeRecipeRequest.Line copy = new SaveCafeRecipeRequest.Line();
      copy.setProductId(l.getProductId());
      copy.setQuantity(BigDecimal.valueOf(
          l.getProductId().equals(r.getProductId()) ? line.getSuggested() : l.getQuantity()));
      lines.add(copy);
    }
    save.setLines(lines);
    CafeRecipeResponse saved = recipeService.save(shopId, userId, save);
    CafeRecipe written = reads.recipe(shopId, r.getTarget());
    CafeRecipeSuggestionMark mark = mark(shopId, userId, r, CafeRecipeSuggestionMark.Action.ACCEPTED);
    mark.setSuggested(line.getSuggested());
    mark.setRecipeUpdatedAt(written == null ? null : written.getUpdatedAt());
    reads.saveMark(mark);
    log.info("Recipe suggestion accepted in shop {} by {}: {} {} {} -> {}", shopId, userId, r.getTarget(),
        r.getProductId(), line.getCurrent(), line.getSuggested());
    return saved;
  }

  /** Hides that recipe line until a newer count of the ingredient changes the numbers. */
  public void ignore(String shopId, String userId, CafeRecipeSuggestionActionRequest request) {
    requireManager(shopId, userId);
    CafeRecipeSuggestionActionRequest r = checked(request);
    if (reads.count(shopId, r.getCountId()) == null) {
      throw new ResourceNotFoundException("Stock count", "id", r.getCountId());
    }
    CafeRecipeSuggestionMark mark = mark(shopId, userId, r, CafeRecipeSuggestionMark.Action.IGNORED);
    CafeRecipeSuggestionMark existing = reads.mark(mark.getId());
    if (existing != null && existing.getAction() == CafeRecipeSuggestionMark.Action.ACCEPTED) {
      return; // a stale ignore must not drop the accept (its recipeUpdatedAt keeps the recipe's other lines)
    }
    if (existing != null) {
      mark.setRecipeUpdatedAt(existing.getRecipeUpdatedAt());
    }
    reads.saveMark(mark);
  }

  /** One ingredient's latest window: its two latest counts. */
  private record Candidate(String productId, CafeStockCount opening, CafeStockCount closing, int openingCounted,
      int closingCounted) {}

  List<Suggestion> build(String shopId, Instant now) {
    List<CafeStockCount> counts = reads.counts(shopId, now.minus(Duration.ofDays(PurchaseSuggestionMath.LOOKBACK_DAYS)));
    if (counts.size() < 2) {
      return List.of();
    }
    Instant firstRecipeAt = reads.firstRecipeAt(shopId);
    if (firstRecipeAt == null) {
      return List.of();
    }
    // ingredient -> the recipes that use it, as (recipe, line)
    Map<String, List<Map.Entry<CafeRecipe, CafeRecipe.Line>>> uses = new LinkedHashMap<>();
    for (CafeRecipe recipe : reads.recipes(shopId)) {
      if (recipe.isNoIngredients() || recipe.getLines() == null) {
        continue;
      }
      for (CafeRecipe.Line line : recipe.getLines()) {
        uses.computeIfAbsent(line.getProductId(), k -> new ArrayList<>()).add(Map.entry(recipe, line));
      }
    }
    List<Candidate> candidates = new ArrayList<>();
    for (String productId : uses.keySet()) {
      CafeStockCount closing = null;
      CafeStockCount opening = null;
      Integer closingCounted = null;
      Integer openingCounted = null;
      for (int i = counts.size() - 1; i >= 0 && opening == null; i--) {
        Integer counted = counted(counts.get(i), productId);
        if (counted == null) {
          continue;
        }
        if (closing == null) {
          closing = counts.get(i);
          closingCounted = counted;
        } else {
          opening = counts.get(i);
          openingCounted = counted;
        }
      }
      // a window starting before the first recipe may hold sales with no consumption record
      if (opening != null && !opening.getCountedAt().isBefore(firstRecipeAt)) {
        candidates.add(new Candidate(productId, opening, closing, openingCounted, closingCounted));
      }
    }
    if (candidates.isEmpty()) {
      return List.of();
    }

    TreeSet<Instant> times = new TreeSet<>(Comparator.reverseOrder());
    counts.forEach(c -> times.add(c.getCountedAt()));
    List<Instant> starts = new ArrayList<>(times);
    Set<String> ids = new HashSet<>();
    candidates.forEach(c -> ids.add(c.productId()));
    Figures f = reads.figures(shopId, starts, now, reads.lotsOf(shopId, ids), ids);
    Map<String, Product> products = reads.products(shopId, ids);
    Set<String> closingIds = new HashSet<>();
    candidates.forEach(c -> closingIds.add(c.closing().getId()));
    Set<String> marked = new HashSet<>();
    Map<String, Set<Instant>> acceptedAt = new HashMap<>();
    for (CafeRecipeSuggestionMark m : reads.marks(shopId, closingIds)) {
      marked.add(m.getId());
      if (m.getAction() == CafeRecipeSuggestionMark.Action.ACCEPTED && m.getRecipeUpdatedAt() != null) {
        acceptedAt.computeIfAbsent(m.getTarget(), k -> new HashSet<>()).add(m.getRecipeUpdatedAt());
      }
    }
    Map<String, Target> onMenu = new HashMap<>();
    CafeRecipeTargets.of(recipeService.loadMenu(shopId)).forEach(t -> onMenu.put(t.target(), t));
    Map<String, List<String>> targetsOfRef = new HashMap<>();
    f.plates().keySet().forEach(ref -> targetsOfRef.put(ref, CafeRecipeTargets.ofLine(ref)));

    List<Suggestion> out = new ArrayList<>();
    for (Candidate c : candidates) {
      // window [opening, closing) = buckets after the closing count's up to the opening count's
      int from = starts.indexOf(c.closing().getCountedAt()) + 1;
      int to = starts.indexOf(c.opening().getCountedAt());
      if (sum(f.unknownUse(), from, to) > 0) {
        continue; // a plate used something unknown: any ingredient could be off
      }
      List<Map.Entry<CafeRecipe, CafeRecipe.Line>> using = uses.get(c.productId());
      Set<String> targets = new HashSet<>();
      using.forEach(e -> targets.add(e.getKey().getTarget()));
      long plates = 0;
      Map<String, Instant> firstSale = new HashMap<>();
      for (Map.Entry<String, long[]> sold : f.plates().entrySet()) {
        List<String> lineTargets = targetsOfRef.get(sold.getKey());
        if (lineTargets.stream().noneMatch(targets::contains)) {
          continue;
        }
        plates += sum(sold.getValue(), from, to);
        Instant[] firsts = f.firstSale().get(sold.getKey());
        for (int b = from; firsts != null && b <= to; b++) {
          Instant at = firsts[b];
          if (at != null) {
            lineTargets.stream().filter(targets::contains)
                .forEach(t -> firstSale.merge(t, at, (x, y) -> x.isBefore(y) ? x : y));
          }
        }
      }
      // a recipe changed after its dish's first sale in the window measured two amounts at once
      Instant closingAt = c.closing().getCountedAt();
      boolean changed = using.stream().map(Map.Entry::getKey).anyMatch(r -> r.getUpdatedAt() != null
          && firstSale.containsKey(r.getTarget()) && r.getUpdatedAt().isAfter(firstSale.get(r.getTarget()))
          && !r.getUpdatedAt().isAfter(closingAt));
      if (changed) {
        continue;
      }
      String id = c.productId();
      Window w = new Window(c.openingCounted(), c.closingCounted(), sum(f.received().get(id), from, to),
          sum(f.thrownAway().get(id), from, to), sum(f.directSales().get(id), from, to),
          sum(f.vendorReturns().get(id), from, to), sum(f.corrections().get(id), from, to),
          sum(f.expected().get(id), from, to), plates);
      if (!RecipeSuggestions.worthShowing(w)) {
        continue;
      }
      double ratio = RecipeSuggestions.ratio(w);
      Product product = products.get(id);
      String baseUnit = product == null ? null : product.getBaseUnit();
      List<Line> lines = new ArrayList<>();
      for (Map.Entry<CafeRecipe, CafeRecipe.Line> e : using) {
        CafeRecipe recipe = e.getKey();
        Target target = onMenu.get(recipe.getTarget());
        if (target == null || marked.contains(
            CafeRecipeSuggestionMark.idOf(shopId, c.closing().getId(), recipe.getTarget(), id))) {
          continue;
        }
        // edited after the count, other than by an accept: the ratio was measured on the old amount
        if (recipe.getUpdatedAt() != null && recipe.getUpdatedAt().isAfter(closingAt)
            && !acceptedAt.getOrDefault(recipe.getTarget(), Set.of()).contains(recipe.getUpdatedAt())) {
          continue;
        }
        int current = e.getValue().getQuantity();
        int suggested = RecipeSuggestions.suggested(current, ratio, baseUnit);
        if (suggested == current) {
          continue;
        }
        Line line = new Line();
        line.setTarget(target.target());
        line.setKind(target.kind().name());
        line.setDishName(target.dishName());
        line.setPortionName(target.portionName());
        line.setGroupName(target.groupName());
        line.setOptionName(target.optionName());
        line.setCurrent(current);
        line.setSuggested(suggested);
        lines.add(line);
      }
      if (lines.isEmpty()) {
        continue;
      }
      String name = product == null ? id : product.getName();
      Suggestion s = new Suggestion();
      s.setProductId(id);
      s.setName(name);
      s.setBaseUnit(baseUnit);
      s.setOpeningCountId(c.opening().getId());
      s.setClosingCountId(c.closing().getId());
      s.setFrom(c.opening().getCountedAt());
      s.setTo(closingAt);
      s.setRealUse(w.real());
      s.setExpected(w.expected());
      s.setRatio(BigDecimal.valueOf(ratio).setScale(2, RoundingMode.HALF_UP).doubleValue());
      s.setPlates(plates);
      s.setRecipeCount(using.size());
      s.setNote(RecipeSuggestions.sharedNote(name, using.size()));
      s.setLines(lines);
      out.add(s);
    }
    out.sort(Comparator.comparing(Suggestion::getName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
    return out;
  }

  /**
   * The count's figure for the window: stock right after the save ({@code systemAtSave + applied}),
   * not the typed amount, because {@code countedAt} is the save time and recipe use between entry
   * and save is in {@code expected}.
   */
  private static Integer counted(CafeStockCount count, String productId) {
    if (count.getLines() == null) {
      return null;
    }
    return count.getLines().stream().filter(l -> productId.equals(l.getProductId()))
        .map(l -> (int) Math.max(0, l.getSystemAtSave() + l.getApplied())).findFirst().orElse(null);
  }

  private static long sum(long[] byBucket, int from, int to) {
    long total = 0;
    for (int b = from; byBucket != null && b <= to && b < byBucket.length; b++) {
      total += byBucket[b];
    }
    return total;
  }

  private static CafeRecipeSuggestionActionRequest checked(CafeRecipeSuggestionActionRequest r) {
    if (r == null || !StringUtils.hasText(r.getCountId()) || !StringUtils.hasText(r.getTarget())
        || !StringUtils.hasText(r.getProductId())) {
      throw new ValidationException("Choose the suggestion: count, recipe and ingredient");
    }
    CafeRecipeSuggestionActionRequest out = new CafeRecipeSuggestionActionRequest();
    out.setCountId(r.getCountId().trim());
    out.setTarget(r.getTarget().trim());
    out.setProductId(r.getProductId().trim());
    return out;
  }

  private static CafeRecipeSuggestionMark mark(String shopId, String userId, CafeRecipeSuggestionActionRequest r,
      CafeRecipeSuggestionMark.Action action) {
    CafeRecipeSuggestionMark m = new CafeRecipeSuggestionMark();
    m.setId(CafeRecipeSuggestionMark.idOf(shopId, r.getCountId(), r.getTarget(), r.getProductId()));
    m.setShopId(shopId);
    m.setCountId(r.getCountId());
    m.setTarget(r.getTarget());
    m.setProductId(r.getProductId());
    m.setAction(action);
    m.setUserId(userId);
    m.setAt(Instant.now());
    return m;
  }

  private void requireManager(String shopId, String userId) {
    if (!StringUtils.hasText(shopId) || !StringUtils.hasText(userId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated or shop not found");
    }
    if (!permissions.hasManagerAccess(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, "Only the owner or a manager can see or answer recipe suggestions");
    }
  }
}
