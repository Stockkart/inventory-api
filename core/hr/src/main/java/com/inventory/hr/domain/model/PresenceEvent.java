package com.inventory.hr.domain.model;

import com.inventory.hr.domain.model.enums.PresenceEventKind;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One geofence crossing the Attendance app reported while its employee was checked in (away-alerts
 * L4.1). Unique {@code (shopId, eventId)}, so a resend is stored once. Kept like punches (L6.1):
 * never deleted by the app.
 *
 * <p>Privacy (L6.1): no coordinates, only the distance from the shop and the accuracy the phone
 * reported, like a punch.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "hr_presence_events")
public class PresenceEvent {

  @Id private String id;
  private String shopId;
  private String employeeId;
  /** The {@code hr_device_pairings} id whose envelope carried the event. */
  private String pairingId;
  /** Id the phone made (a UUID); unique in the shop. */
  private String eventId;
  private PresenceEventKind kind;
  /**
   * When it happened: the phone's time when it lies within the punch window rules (at most 24 h
   * old, at most 5 min ahead of the server), else {@code receivedAt}.
   */
  private Instant at;
  /** The time the phone sent, as sent. */
  private Instant phoneTime;
  /** Server time the event arrived. */
  private Instant receivedAt;
  /** Whole metres from the shop point; null when the phone had no position with the event. */
  private Integer distanceMetres;
  private Integer accuracyMetres;
  /** The position was a mock location; null = false. */
  private Boolean mock;
  /**
   * Set once, by {@code PresenceAwayJob}, when this LEFT event's stretch raised its alerts; null =
   * not (yet) alerted. The job claims it with a conditional update so no stretch alerts twice.
   */
  private Instant notifiedAt;
  /**
   * Set by {@code PresenceAwayJob} when this LEFT event will never alert: its stretch ended before
   * the limit, or it is not the start of a stretch (a LEFT while already away). Keeps the job's
   * partial index to the events that still might. null = not settled.
   */
  private Instant settledAt;
}
