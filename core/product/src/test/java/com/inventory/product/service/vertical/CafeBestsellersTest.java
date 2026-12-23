package com.inventory.product.service.vertical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

class CafeBestsellersTest {

  @Test
  void aFailedQueryMarksNothingInsteadOfBreakingTheMenu() {
    MongoTemplate template = mock(MongoTemplate.class);
    when(template.getCollectionName(org.mockito.ArgumentMatchers.any())).thenThrow(new IllegalStateException("mongo down"));
    CafeBestsellers bestsellers = new CafeBestsellers(template);

    assertThat(bestsellers.forShop("shop-1")).isEmpty();
  }

  @Test
  void aFailureIsNotRetriedOnEveryGuestRequest() {
    MongoTemplate template = mock(MongoTemplate.class);
    when(template.getCollectionName(org.mockito.ArgumentMatchers.any())).thenThrow(new IllegalStateException("mongo down"));
    CafeBestsellers bestsellers = new CafeBestsellers(template);

    bestsellers.forShop("shop-1");
    bestsellers.forShop("shop-1");

    verify(template, times(1)).getCollectionName(org.mockito.ArgumentMatchers.any());
  }
}
