package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

import com.inventory.product.domain.model.VerticalSchemaDocument;
import com.inventory.product.domain.repository.VerticalSchemaRepository;
import com.inventory.product.rest.dto.response.VerticalSummaryResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class VerticalSchemaServiceTest {

  @Mock private VerticalSchemaRepository schemaRepository;
  @InjectMocks private VerticalSchemaService service;

  @Test
  void hrIsListedOnlyWhenAskedFor() {
    when(schemaRepository.findByStatus("ACTIVE"))
        .thenReturn(List.of(active("medical"), active("hr")));

    assertEquals(List.of("medical"), ids(null));
    assertEquals(List.of("medical"), ids(List.of()));
    assertEquals(List.of("medical"), ids(List.of("medical", "other")));
    assertEquals(List.of("medical", "hr"), ids(List.of("HR")));
  }

  private List<String> ids(List<String> include) {
    return service.listActiveVerticals(include).stream()
        .map(VerticalSummaryResponse::getVerticalId)
        .toList();
  }

  private static VerticalSchemaDocument active(String verticalId) {
    VerticalSchemaDocument doc = new VerticalSchemaDocument();
    doc.setVerticalId(verticalId);
    doc.setVersion("1.0.0");
    doc.setStatus("ACTIVE");
    return doc;
  }
}
