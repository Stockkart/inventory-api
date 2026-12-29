package com.inventory.hr.rest.dto.request;

import java.util.List;
import lombok.Data;

/**
 * {@code POST /api/v1/hr/attendance-app/presence-events} (away-alerts L4.1): 1–20 geofence events,
 * oldest first. Field names match {@code PresenceEventsRequest} in {@code attendance-protocol}.
 * Carries no coordinates (L6.1).
 */
@Data
public class PresenceEventsRequest {
  private List<Event> events;

  /** One event; {@code kind} and {@code phoneTime} are checked by the service. */
  @Data
  public static class Event {
    /** UUID made on the phone, at most 64 characters. */
    private String eventId;
    /** LEFT or RETURNED. */
    private String kind;
    /** ISO instant, like {@code 2026-12-29T08:35:00Z}. */
    private String phoneTime;
    private Integer distanceMetres;
    private Integer accuracyMetres;
    private Boolean mock;
  }
}
