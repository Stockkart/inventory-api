package com.inventory.hr.rest.dto.response;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A notice in the Stockkart Team app ({@code GET /hr/worker/notices}, R3.3). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class WorkerNoticeResponse {
  private String id;
  private String title;
  private String body;
  private boolean important;
  private String sentByName;
  private Instant createdAt;
  private boolean read;
}
