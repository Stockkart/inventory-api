package com.inventory.product.service.vertical;

import com.inventory.product.domain.model.CafeTableGroup;
import com.inventory.product.rest.dto.response.CafeCaptainChoices;
import com.inventory.product.rest.dto.response.CafeCaptainChoices.Kind;
import com.inventory.product.rest.dto.response.CafeCaptainChoices.Person;
import com.inventory.user.api.ShopTeam;
import com.inventory.user.api.port.StaffNamesPort;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * The captain picker's names (cafe-dine-in-ux I6): active employees through {@link StaffNamesPort}
 * (empty without HR on the plan), the shop's logins through {@link ShopTeam} (always), merged by
 * name without regard to case, and the shop's recent captains. Three reads.
 */
@Service
public class CafeCaptains {

  /** How far back recent captains are looked for, and how many sessions are read at most. */
  private static final Duration RECENT_WINDOW = Duration.ofDays(7);

  private static final int RECENT_SESSIONS = 50;

  private final StaffNamesPort staffNames;
  private final ShopTeam shopTeam;
  private final MongoTemplate mongoTemplate;

  public CafeCaptains(StaffNamesPort staffNames, ShopTeam shopTeam, MongoTemplate mongoTemplate) {
    this.staffNames = staffNames;
    this.shopTeam = shopTeam;
    this.mongoTemplate = mongoTemplate;
  }

  public CafeCaptainChoices choices(String shopId) {
    CafeTableService.requireShop(shopId);
    Map<String, Person> byName = new LinkedHashMap<>();
    staffNames.activeNames(shopId).forEach(n -> add(byName, n, Kind.EMPLOYEE));
    shopTeam.activeLoginNames(shopId).forEach(n -> add(byName, n, Kind.LOGIN));
    List<Person> people = new ArrayList<>(byName.values());
    people.sort(Comparator.comparing(Person::name, String.CASE_INSENSITIVE_ORDER));
    return new CafeCaptainChoices(people, recent(shopId));
  }

  /** The first kind seen wins: employees are added first. */
  private static void add(Map<String, Person> byName, String name, Kind kind) {
    if (StringUtils.hasText(name)) {
      String clean = name.trim();
      byName.putIfAbsent(clean.toLowerCase(Locale.ROOT), new Person(clean, kind));
    }
  }

  /** On {shopId, …} of {@code shop_table_status}; a week of one shop's sessions at most. */
  private List<String> recent(String shopId) {
    Query query =
        Query.query(
                Criteria.where("shopId").is(shopId)
                    .and("captainName").exists(true)
                    .and("createdAt").gte(Instant.now().minus(RECENT_WINDOW)))
            .with(Sort.by(Sort.Direction.DESC, "createdAt"))
            .limit(RECENT_SESSIONS);
    query.fields().include("captainName").include("createdAt");
    Map<String, String> seen = new LinkedHashMap<>();
    for (CafeTableGroup g : mongoTemplate.find(query, CafeTableGroup.class)) {
      if (StringUtils.hasText(g.getCaptainName()) && seen.size() < CafeCaptainChoices.RECENT) {
        String name = g.getCaptainName().trim();
        seen.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
      }
    }
    return List.copyOf(seen.values());
  }
}
