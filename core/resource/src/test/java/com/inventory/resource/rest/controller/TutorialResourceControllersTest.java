package com.inventory.resource.rest.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.inventory.resource.rest.dto.request.TutorialResourceActiveRequest;
import com.inventory.resource.rest.dto.request.UpsertTutorialResourceRequest;
import com.inventory.resource.rest.dto.response.AdminTutorialResourceResponse;
import com.inventory.resource.rest.dto.response.TutorialResourceResponse;
import com.inventory.resource.service.TutorialResourceAdminService;
import com.inventory.resource.service.TutorialResourceService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class TutorialResourceControllersTest {

  @Mock private TutorialResourceService readService;
  @Mock private TutorialResourceAdminService adminService;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    mvc = MockMvcBuilders.standaloneSetup(
            new TutorialResourceController(readService), new TutorialResourceAdminController(adminService))
        .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
        .build();
  }

  @Test
  void forRoutePassesTheVertical() throws Exception {
    when(readService.listForRoute("/dashboard/product-entry", "cafe", true)).thenReturn(List.of());

    mvc.perform(get("/api/v1/resources/for-route").param("path", "/dashboard/product-entry")
            .param("vertical", "cafe").param("media", "r2"))
        .andExpect(status().isOk());
    verify(readService).listForRoute("/dashboard/product-entry", "cafe", true);
  }

  @Test
  void forRouteWithoutAVerticalStillWorks() throws Exception {
    when(readService.listForRoute(eq("/dashboard/history"), isNull(), eq(false))).thenReturn(List.of(
        TutorialResourceResponse.builder().videoKey("help-history").media(
            TutorialResourceResponse.MediaResponse.builder().provider("R2").durationSec(140).build()).build()));

    mvc.perform(get("/api/v1/resources/for-route").param("path", "/dashboard/history"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].videoKey").value("help-history"))
        .andExpect(jsonPath("$.data[0].media.provider").value("R2"))
        .andExpect(jsonPath("$.data[0].media.durationSec").value(140));
  }

  @Test
  void upsertRecordsTheSignedInAdmin() throws Exception {
    when(adminService.upsert(eq("help-history"), any(UpsertTutorialResourceRequest.class), eq("a1")))
        .thenReturn(AdminTutorialResourceResponse.builder().videoKey("help-history").isPublic(false).active(true).build());

    mvc.perform(put("/api/v1/admin/resources/help-history")
            .requestAttr("adminId", "a1")
            .contentType("application/json")
            .content("{\"title\":\"History\",\"youtubeUrl\":\"https://youtu.be/dQw4w9WgXcQ\",\"isPublic\":false,\"active\":true}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.videoKey").value("help-history"))
        .andExpect(jsonPath("$.data.isPublic").value(false))
        .andExpect(jsonPath("$.data.active").value(true));
  }

  @Test
  void upsertReadsIsPublicFromTheBody() throws Exception {
    when(adminService.upsert(eq("stockkart-overview"), any(), eq("a1")))
        .thenAnswer(inv -> {
          UpsertTutorialResourceRequest body = inv.getArgument(1);
          return AdminTutorialResourceResponse.builder().videoKey("stockkart-overview")
              .isPublic(Boolean.TRUE.equals(body.getIsPublic())).build();
        });

    mvc.perform(put("/api/v1/admin/resources/stockkart-overview")
            .requestAttr("adminId", "a1")
            .contentType("application/json")
            .content("{\"title\":\"Overview\",\"youtubeUrl\":\"https://youtu.be/dQw4w9WgXcQ\",\"isPublic\":true,\"active\":true}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.isPublic").value(true));
  }

  @Test
  void activeSwitchRecordsTheAdmin() throws Exception {
    when(adminService.setActive(eq("help-history"), any(TutorialResourceActiveRequest.class), eq("a1")))
        .thenReturn(AdminTutorialResourceResponse.builder().videoKey("help-history").active(false).build());

    mvc.perform(patch("/api/v1/admin/resources/help-history/active")
            .requestAttr("adminId", "a1")
            .contentType("application/json")
            .content("{\"active\":false}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.active").value(false));
  }
}
