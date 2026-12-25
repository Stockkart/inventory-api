package com.inventory.app.cafe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import com.inventory.metrics.MetricsWrapper;
import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.plugins.cafe.CafeKotPunchService;
import com.inventory.plugins.cafe.CafeSequenceService;
import com.inventory.plugins.cafe.domain.CafeKot;
import com.inventory.plugins.cafe.domain.CafeKotLine;
import com.inventory.plugins.cafe.domain.CafeKotRepository;
import com.inventory.product.service.api.CafeCartPunchPortImpl;
import com.inventory.product.service.vertical.CafeCartPuncher;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

/**
 * One press of Print KOT sends every unsent line on the bill, whoever added it. These run the real
 * punch (cart write in product, tickets in the cafe plugin) against a real MongoDB, because with a
 * mocked punch one order's food could go out under another order's type and no test would notice.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class CafeOrderTypePunchIT {

  private MongoClient client;
  private MongoTemplate template;
  private CafeKotPunchService service;

  @BeforeEach
  void connect() {
    client = MongoClients.create(System.getProperty("stockkart.test.mongo.uri"));
    template = new MongoTemplate(client, "cafe_order_type_it");
    template.getDb().drop();
    service =
        new CafeKotPunchService(
            new CafeCartPunchPortImpl(template, new CafeCartPuncher(template)),
            new MongoRepositoryFactory(template).getRepository(CafeKotRepository.class),
            new CafeSequenceService(template, mock(MetricsWrapper.class)));
  }

  @AfterEach
  void drop() {
    template.getDb().drop();
    client.close();
  }

  @Test
  void aStrandedDineInOrderIsNotMarkedTakeAway() {
    // Order A put its lines on the bill and died before its punch; then B's Print KOT is pressed.
    bill(line("qr:A:0", "Tea", "DINE_IN"), line("qr:B:0", "Cake", "TAKE_AWAY"));

    List<CafeKot> tickets = service.punch("s1", "u1", "p1", "qr-B", CafeOrderType.DINE_IN);

    assertEquals(
        Map.of(CafeOrderType.DINE_IN, List.of("Tea"), CafeOrderType.TAKE_AWAY, List.of("Cake")),
        foodByType(tickets));
    assertEquals(List.of(), service.punch("s1", "u1", "p1", "qr-A", CafeOrderType.DINE_IN));
    assertEquals(2, template.getCollection("cafe_kots").countDocuments(), "nothing cooked twice");
  }

  @Test
  void anUnsentSellLineInAGuestPressIsDineIn() {
    bill(line(null, "Coffee", null), line("qr:B:0", "Cake", "TAKE_AWAY"));

    List<CafeKot> tickets = service.punch("s1", "u1", "p1", "qr-B", CafeOrderType.DINE_IN);

    assertEquals(
        Map.of(CafeOrderType.DINE_IN, List.of("Coffee"), CafeOrderType.TAKE_AWAY, List.of("Cake")),
        foodByType(tickets));
  }

  @Test
  void aReplayReturnsTheFirstTypeWhateverItAsksFor() {
    bill(line(null, "Coffee", null));
    service.punch("s1", "u1", "p1", "key-1", CafeOrderType.TAKE_AWAY);

    List<CafeKot> replayed = service.punch("s1", "u1", "p1", "key-1", CafeOrderType.DINE_IN);

    assertEquals(Map.of(CafeOrderType.TAKE_AWAY, List.of("Coffee")), foodByType(replayed));
  }

  private void bill(Document... lines) {
    template
        .getCollection("purchases")
        .insertOne(new Document("_id", "p1").append("shopId", "s1").append("items", List.of(lines)));
  }

  private static Document line(String lineRef, String name, String orderType) {
    Document line =
        new Document("sellableRef", "menu:" + name)
            .append("name", name)
            .append("department", "KITCHEN")
            .append("baseQuantity", 1);
    if (lineRef != null) {
      line.append("lineRef", lineRef);
    }
    if (orderType != null) {
      line.append("orderType", orderType);
    }
    return line;
  }

  private static Map<CafeOrderType, List<String>> foodByType(List<CafeKot> tickets) {
    return new ArrayList<>(tickets)
        .stream()
            .collect(
                Collectors.toMap(
                    CafeKot::getOrderType,
                    kot -> kot.getLines().stream().map(CafeKotLine::getName).toList()));
  }
}
