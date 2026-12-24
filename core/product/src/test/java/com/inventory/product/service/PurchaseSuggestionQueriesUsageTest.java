package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ProductRepository;
import com.inventory.product.service.PurchaseSuggestionQueries.Usage;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/** Only a cafe has recipe use, throw-aways and counts: any other shop skips those three reads. */
class PurchaseSuggestionQueriesUsageTest {

  private final MongoTemplate mongo = mock(MongoTemplate.class);
  private final PurchaseSuggestionQueries queries = new PurchaseSuggestionQueries(mongo, mock(ProductRepository.class));

  private Usage usageOf(String vertical) {
    Shop shop = new Shop();
    shop.setVerticalId(vertical);
    when(mongo.findOne(any(Query.class), eq(Shop.class))).thenReturn(shop);
    Instant now = Instant.parse("2026-12-09T06:00:00Z");
    return queries.usage("shop-1", List.of(now.minusSeconds(86_400)), now, now.minusSeconds(86_400));
  }

  @Test
  void aShopThatIsNotACafeReadsNoneOfTheThreeCollections() {
    Usage usage = usageOf("medical");

    assertThat(usage).isSameAs(Usage.NONE);
    verify(mongo, never()).getCollection(anyString());
  }

  @Test
  void aShopWithNoRecordIsNotACafe() {
    when(mongo.findOne(any(Query.class), eq(Shop.class))).thenReturn(null);
    Instant now = Instant.now();

    assertThat(queries.usage("gone", List.of(now), now, now)).isSameAs(Usage.NONE);
    verify(mongo, never()).getCollection(anyString());
  }
}
