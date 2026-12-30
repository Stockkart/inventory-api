package com.inventory.hr.rest.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.inventory.hr.domain.model.AttendanceSession;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.PunchDirection;
import com.inventory.hr.domain.model.enums.WorkerJoinStatus;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * {@code GET /api/v1/hr/worker/me}: everything the Stockkart Team app needs to choose and
 * draw its screen (worker-app R6.1, R3.10, R5.5, R5.6, R6.4, R6.5, R10.1). The server decides
 * {@link #state} in R6.1 order; the optional sections are present exactly as their comments say,
 * and {@link #modules} is {@code WorkerModules.forShop} when ACTIVE and empty otherwise (R6.4).
 * Mirrored field for field in {@code attendance-protocol/src/worker.types.ts}.
 *
 * <p>Privacy (R8.9, R11.2): nothing here can carry a token, a proof, photo bytes, pay, bank or UPI
 * details; the photo travels as a Bearer-protected URL. The account's phone and e-mail stay out of
 * {@code toString} so a log line never carries them.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class WorkerStateResponse {

  /** Where the account stands, decided by the server in R6.1 order. */
  public enum State {
    /** No shop, no linked ACTIVE employee, no open request: the Join screen (R3.1, R5.5). */
    NO_SHOP,
    /** One request waiting for a manager: the Waiting screen (R3.10). */
    PENDING,
    /** A linked ACTIVE employee, WORKER or staff: Home (R6.4, R5.6). */
    ACTIVE,
    /** A staff account with no linked employee anywhere: the Blocked screen (R5.6). */
    STAFF_NO_EMPLOYEE
  }

  private State state;
  private Account account;
  /** {@code PENDING} only: the one open request. */
  private JoinRequestSelfResponse request;
  /** {@code NO_SHOP} only: the last rejection or withdrawal within 90 days, if any (R4.12). */
  private LastOutcome lastOutcome;
  /** {@code ACTIVE} only. */
  private Shop shop;
  /** {@code ACTIVE} only. */
  private EmployeeSummary employee;
  /** Server-computed module keys in display order; {@code []} unless {@code ACTIVE} (R6.4, R6.6). */
  private List<String> modules;
  /** {@code ACTIVE} only (R7.1). */
  private Pairing pairing;
  /** {@code ACTIVE} only: the Attendance tile line (R6.5). */
  private Today today;
  /** The banner stack (R10.1). */
  private Notifications notifications;
  /**
   * {@code ACTIVE} only: notices not yet opened among the newest 50 the Notices page lists
   * (team-app-fixes R12.1, R3); null in every other state.
   */
  private Long unreadNotices;
  private Instant serverTime;
  /**
   * A staff account with an HR permission other than SELF_CHECK_IN in its shop, on a plan with
   * the Team app's entitlement: the Team section (team-app-manager R1.1). Left out of the JSON
   * otherwise, so the answer of every other account stays exactly as it was. Independent of
   * {@link #state}: STAFF_NO_EMPLOYEE and ACTIVE both carry it, so older apps keep routing as
   * before (R1.4, R1.5).
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  private Team team;
  /**
   * {@code ACTIVE} only: the days from today back to 7 days (the attendance-request window) whose
   * hours cross midnight, newest first (employee-shifts S6.3). Left out of the JSON when no day
   * does, so everyone with same-day hours gets the answer as before.
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  private List<NightDay> nightDays;

  /** The signed-in account as the app shows it. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Account {
    private String userId;
    private String name;
    @ToString.Exclude private String email;
    /** 10 digits; null for a staff account created before the phone was required. */
    @ToString.Exclude private String phone;
    /** {@code /api/v1/users/{userId}/photo}, fetched with the session; null when no photo. */
    private String photoUrl;
    /** The {@code UserRole} name. */
    private String role;
  }

  /** The last decided request within 90 days (R4.12). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class LastOutcome {
    private String id;
    /** {@code REJECTED} or {@code WITHDRAWN}. */
    private WorkerJoinStatus status;
    private String shopName;
    /** The approver's reason, word for word; null when none was given (R4.7). */
    private String reason;
    private Instant decidedAt;
  }

  /** The shop the account is ACTIVE in. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Shop {
    private String shopId;
    private String shopName;
  }

  /** The linked employee, without pay or bank fields (R11.2). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class EmployeeSummary {
    private String employeeId;
    private String code;
    private String name;
    /** yyyy-MM-dd. */
    private String joinDate;
    private EmployeeStatus status;
  }

  /** Whether this worker has a paired phone; never a key or installation id. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Pairing {
    private PairingStateResponse.State state;
    /** {@code PAIRED} only. */
    private String pairingId;
  }

  /** Today's attendance line (R6.5), from today's punches by the day-derivation rule. */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Today {
    /** Today's attendance day, yyyy-MM-dd, Asia/Kolkata. */
    private String date;
    /** HH:mm of the first punch today; null = "Not checked in". */
    private String in;
    /** HH:mm of today's last check-out; null before the first one. */
    private String out;
    /** IN with an even number of punches today (none included), else OUT (R13.1). */
    private PunchDirection nextDirection;
    /** Today's sessions oldest first; the last has {@code out} null while checked in. */
    private List<AttendanceSession> sessions;
    /** Σ complete sessions today after the break rule; null when none is complete yet. */
    private Integer workedMinutes;
  }

  /**
   * A day whose hours cross midnight (employee-shifts S6.3): a time before {@code
   * nextMorningBefore} ({@code HH:mm}), or earlier than the one before it, is on the next morning,
   * and until then on the next calendar date the work date is still {@code date}.
   */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class NightDay {
    /** yyyy-MM-dd. */
    private String date;
    private String nextMorningBefore;
  }

  /** The unread rows for the banner stack (R10.1). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Notifications {
    private long unread;
    /** Newest unread first, at most 3. */
    private List<HrNotificationResponse> top;
  }

  /** The Team section of an owner or manager (team-app-manager R1.1–R1.3). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Team {
    /** The account's shop: the one its token works in (D10). */
    private String shopId;
    private String shopName;
    /** Effective HR permission names in enum order, as {@code GET /shops/me/access} gives them. */
    private List<String> permissions;
    /** {@code TeamModules.of} keys in display order (R1.2). */
    private List<String> modules;
    private TeamCounts counts;
  }

  /** The red counts on the Team tiles (R1.3, R6.4). */
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class TeamCounts {
    /** Requests waiting that this person may decide, at most 99. */
    private int approvals;
  }
}
