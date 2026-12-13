package com.inventory.resource.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.resource.domain.model.TutorialResource;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexOperations;

@ExtendWith(MockitoExtension.class)
class HelpVideoIndexMigrationTest {

  @Mock private MongoTemplate mongoTemplate;
  @Mock private IndexOperations indexOps;
  @InjectMocks private HelpVideoIndexMigration migration;

  @Test
  void ensuresAUniqueVideoKeyIndex() {
    when(mongoTemplate.indexOps(TutorialResource.class)).thenReturn(indexOps);

    migration.run();

    ArgumentCaptor<IndexDefinition> index = ArgumentCaptor.forClass(IndexDefinition.class);
    verify(indexOps).ensureIndex(index.capture());
    assertThat(index.getValue().getIndexKeys()).isEqualTo(new Document("videoKey", 1));
    Document options = index.getValue().getIndexOptions();
    assertThat(options.get("unique")).isEqualTo(true);
    assertThat(options.get("name")).isEqualTo(HelpVideoIndexMigration.VIDEO_KEY_INDEX);
  }

  @Test
  void aFailureIsLoggedNotThrown() {
    when(mongoTemplate.indexOps(TutorialResource.class)).thenReturn(indexOps);
    when(indexOps.ensureIndex(any())).thenThrow(new IllegalStateException("duplicate key"));

    assertThatCode(migration::run).doesNotThrowAnyException();
  }
}
