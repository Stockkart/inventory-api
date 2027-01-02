package com.inventory.resource.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

/**
 * Builds the repositories the way Spring Data does at boot (no database): a method name that
 * cannot be turned into a query, or a fragment that does not fit, fails here instead of at startup.
 */
class BrokerCourseRepositoriesTest {

  private static MongoRepositoryFactory factory(MongoTemplate mongoTemplate) {
    MongoCustomConversions conversions = new MongoCustomConversions(List.of());
    MongoMappingContext context = new MongoMappingContext();
    context.setSimpleTypeHolder(conversions.getSimpleTypeHolder()); // Instant is a value, not a document
    MappingMongoConverter converter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, context);
    converter.setCustomConversions(conversions);
    converter.afterPropertiesSet();
    when(mongoTemplate.getConverter()).thenReturn(converter);
    return new MongoRepositoryFactory(mongoTemplate);
  }

  @Test
  void theSectionRepositorysQueriesCanBeDerived() {
    BrokerCourseSectionRepository repository =
        factory(mock(MongoTemplate.class)).getRepository(BrokerCourseSectionRepository.class);

    assertThat(repository).isNotNull();
  }

  @Test
  void theProgressRepositoryTakesItsAtomicWritesFromTheFragment() {
    MongoTemplate mongoTemplate = mock(MongoTemplate.class);

    BrokerCourseProgressRepository repository = factory(mongoTemplate).getRepository(
        BrokerCourseProgressRepository.class, new BrokerCourseProgressRepositoryImpl(mongoTemplate));

    assertThat(repository).isNotNull();
  }
}
