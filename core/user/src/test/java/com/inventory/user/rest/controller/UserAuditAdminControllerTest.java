package com.inventory.user.rest.controller;

import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.inventory.user.rest.dto.response.AuditUserDetailResponse;
import com.inventory.user.rest.dto.response.AuditUserRow;
import com.inventory.user.rest.dto.response.AuditUsersPageResponse;
import com.inventory.user.rest.dto.response.AuditUsersSummary;
import com.inventory.user.service.UserAuditService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class UserAuditAdminControllerTest {

  @Mock private UserAuditService service;

  @InjectMocks private UserAuditAdminController controller;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    mvc = MockMvcBuilders.standaloneSetup(controller)
        .setMessageConverters(new ByteArrayHttpMessageConverter(), new MappingJackson2HttpMessageConverter(mapper))
        .build();
  }

  @Test
  void listPassesRawParametersAndReturnsJsonPage() throws Exception {
    when(service.list(any(), any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(AuditUsersPageResponse.builder()
            .entries(List.of(AuditUserRow.builder().userId("U1").build()))
            .page(0).size(25).totalItems(1).totalPages(1)
            .summary(AuditUsersSummary.builder().totalUsers(1).build()).build());

    mvc.perform(get("/api/v1/admin/audit/users").param("q", "asha").param("role", "OWNER")
            .param("shopId", "S1").param("active", "true").param("membership", "OWNER")
            .param("multiShop", "false").param("sort", "name").param("page", "1").param("size", "50")
            .accept("application/json"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.entries[0].userId").value("U1"))
        .andExpect(jsonPath("$.data.summary.totalUsers").value(1));
    verify(service).list("asha", "OWNER", "S1", true, "OWNER", false, "name", 1, 50);
  }

  @Test
  void exportReturnsCsvNotTheDetailRoute() throws Exception {
    when(service.csv(any(), any(), any(), any(), any(), any(), any()))
        .thenReturn("a,b\r\n".getBytes(StandardCharsets.UTF_8));

    mvc.perform(get("/api/v1/admin/audit/users/export").accept("text/csv"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", startsWith("text/csv")))
        .andExpect(header().string("Content-Disposition", "attachment"))
        .andExpect(content().string("a,b\r\n"));
  }

  @Test
  void userIdRouteReturnsDetail() throws Exception {
    when(service.detail("U1")).thenReturn(AuditUserDetailResponse.builder()
        .user(AuditUserRow.builder().userId("U1").build()).pendingInvitations(List.of())
        .pendingJoinRequests(List.of()).build());

    mvc.perform(get("/api/v1/admin/audit/users/U1").accept("application/json"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.user.userId").value("U1"));
  }
}
