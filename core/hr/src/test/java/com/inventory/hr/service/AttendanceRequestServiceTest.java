package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.AttendanceRequest;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.enums.AttendanceRequestReason;
import com.inventory.hr.domain.repository.AttendanceRequestRepository;
import com.inventory.hr.rest.dto.request.CreateAttendanceRequestRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** The request form's rules (team-app-requests-notices R2.1), before anything is stored. */
@ExtendWith(MockitoExtension.class)
class AttendanceRequestServiceTest {

  /** 2026-12-10 14:00 IST. */
  private static final Instant NOW = Instant.parse("2026-12-10T08:30:00Z");

  @Mock private WorkerPairingService workerPairingService;
  @Mock private AttendanceRequestRepository requestRepository;
  @InjectMocks private AttendanceRequestService service;

  @BeforeEach
  void setUp() {
    service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
    Employee e = new Employee();
    e.setId("e1");
    e.setShopId("s1");
    lenient().when(workerPairingService.linkedActiveEmployee("u1")).thenReturn(e);
  }

  private static CreateAttendanceRequestRequest ask(String date, String in, String out,
      AttendanceRequestReason reason, String note) {
    CreateAttendanceRequestRequest r = new CreateAttendanceRequestRequest();
    r.setDate(date);
    r.setCheckIn(in);
    r.setCheckOut(out);
    r.setReason(reason);
    r.setNote(note);
    return r;
  }

  private String refusal(CreateAttendanceRequestRequest r) {
    return assertThrows(ValidationException.class, () -> service.create("u1", r)).getMessage();
  }

  @Test
  void theFormIsCheckedInPlainWords() {
    AttendanceRequestReason none = AttendanceRequestReason.NO_INTERNET;
    assertEquals("Pick the day", refusal(ask("10-12-2026", "09:00", null, none, null)));
    assertEquals("You cannot ask for a day that has not come yet",
        refusal(ask("2026-12-11", "09:00", null, none, null)));
    assertEquals("You can ask for today or the last 7 days only",
        refusal(ask("2026-12-02", "09:00", null, none, null)));
    assertEquals("Give the check-in time, the check-out time, or both",
        refusal(ask("2026-12-09", null, " ", none, null)));
    assertEquals("Check-in must be a time like 09:30",
        refusal(ask("2026-12-09", "9am", null, none, null)));
    assertEquals("Check-out must be after check-in",
        refusal(ask("2026-12-09", "18:00", "18:00", none, null)));
    assertEquals("A time today cannot be later than now",
        refusal(ask("2026-12-10", "09:00", "14:30", none, null)));
    assertEquals("Choose why you could not check in",
        refusal(ask("2026-12-09", "09:00", null, null, null)));
    assertEquals("Write a short reason",
        refusal(ask("2026-12-09", "09:00", null, AttendanceRequestReason.OTHER, "  ")));
    verify(requestRepository, never()).insert(any(AttendanceRequest.class));
  }

  @Test
  void textTimesReadPlainly() {
    assertEquals("(in 09:10, out 18:30)", AttendanceRequestService.times("09:10", "18:30"));
    assertEquals("(out 18:30)", AttendanceRequestService.times(null, "18:30"));
  }
}
