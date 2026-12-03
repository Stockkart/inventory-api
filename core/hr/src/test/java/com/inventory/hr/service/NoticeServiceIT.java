package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.Employee;
import com.inventory.hr.domain.model.HrNotice;
import com.inventory.hr.domain.model.HrNotification;
import com.inventory.hr.domain.model.enums.EmployeeStatus;
import com.inventory.hr.domain.model.enums.HrNotificationType;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.domain.model.enums.NoticeAudience;
import com.inventory.hr.domain.model.enums.NoticeStatus;
import com.inventory.hr.domain.repository.HrNoticeRepository;
import com.inventory.hr.rest.dto.request.CreateNoticeRequest;
import com.inventory.hr.rest.dto.response.NoticeRecipientResponse;
import com.inventory.hr.rest.dto.response.NoticeResponse;
import com.inventory.hr.rest.dto.response.WorkerNoticeResponse;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Notices against a real MongoDB (team-app-requests-notices R3): who a notice can go to, sending
 * to everyone or to chosen employees (one banner row each), the app's list and reading, the web's
 * read counts and who read it, and withdrawing (gone from the app, banners removed). Runs only
 * with {@code -Dstockkart.test.mongo.uri=…}.
 */
@EnabledIfSystemProperty(named = "stockkart.test.mongo.uri", matches = ".+")
class NoticeServiceIT {

  private static final String OWNER = "owner-1";
  private static HrMongoItSupport it;
  private static NoticeService service;
  private static WorkerPairingService pairing;

  @BeforeAll
  static void setUp() {
    it = new HrMongoItSupport("notices");
    MongoRepositoryFactory repos = new MongoRepositoryFactory(it.template);
    pairing = mock(WorkerPairingService.class);
    HrPermissionGuard guard = mock(HrPermissionGuard.class);
    when(guard.require(anyString(), anyString(), any(HrPermission.class)))
        .thenReturn(EnumSet.allOf(HrPermission.class));
    HrUserNames names = mock(HrUserNames.class);
    when(names.namesOf(any())).thenReturn(Map.of(OWNER, "Ravi Sharma"));

    service = new NoticeService();
    ReflectionTestUtils.setField(service, "noticeRepository",
        repos.getRepository(HrNoticeRepository.class));
    ReflectionTestUtils.setField(service, "guard", guard);
    ReflectionTestUtils.setField(service, "userNames", names);
    ReflectionTestUtils.setField(service, "notificationService", it.notifications);
    ReflectionTestUtils.setField(service, "workerPairingService", pairing);
    ReflectionTestUtils.setField(service, "mongoTemplate", it.template);
    ReflectionTestUtils.setField(service, "metrics", it.metrics);
  }

  @AfterAll
  static void tearDown() {
    if (it != null) {
      it.close();
    }
  }

  /** Two linked workers, one employee without a login, one who left, and the owner as an employee. */
  private static Employee[] shop(String shop) {
    Employee asha = it.employee(shop, "EMP-001", "Asha", shop + "-asha");
    Employee bala = it.employee(shop, "EMP-002", "Bala", shop + "-bala");
    Employee noLogin = it.employee(shop, "EMP-003", "Chitra", null);
    Employee left = it.employee(shop, "EMP-004", "Dev", shop + "-dev");
    left.setStatus(EmployeeStatus.EXITED);
    it.template.save(left);
    Employee owner = it.employee(shop, "EMP-005", "Ravi", OWNER);
    when(pairing.linkedActiveEmployee(asha.getUserId())).thenReturn(asha);
    when(pairing.linkedActiveEmployee(bala.getUserId())).thenReturn(bala);
    return new Employee[] {asha, bala, noLogin, left, owner};
  }

  private static CreateNoticeRequest notice(NoticeAudience audience, String... employeeIds) {
    CreateNoticeRequest r = new CreateNoticeRequest();
    r.setTitle("  Shop closed on Sunday  ");
    r.setBody("We are closed this Sunday for the festival. See you on Monday.");
    r.setAudience(audience);
    r.setEmployeeIds(List.of(employeeIds));
    return r;
  }

  private static List<HrNotification> rows(String noticeId) {
    return it.template.find(Query.query(Criteria.where("noticeId").is(noticeId)),
        HrNotification.class);
  }

  @Test
  void recipientsAreTheLinkedActiveEmployeesWithoutTheSender() {
    shop("s-recipients");

    List<NoticeRecipientResponse> to = service.recipients(OWNER, "s-recipients");

    assertEquals(List.of("Asha", "Bala"), to.stream().map(NoticeRecipientResponse::getName).toList());
  }

  @Test
  void everyoneGoesToEachLinkedWorkerWithOneBannerEach() {
    Employee[] e = shop("s-everyone");

    NoticeResponse sent = service.create(OWNER, "s-everyone", notice(NoticeAudience.EVERYONE));

    assertEquals("Shop closed on Sunday", sent.getTitle());
    assertEquals(NoticeStatus.ACTIVE, sent.getStatus());
    assertEquals(2, sent.getRecipientCount());
    assertEquals(0, sent.getReadCount());
    assertEquals("Ravi Sharma", sent.getSentByName());
    List<HrNotification> banners = rows(sent.getId());
    assertEquals(2, banners.size());
    assertTrue(banners.stream().allMatch(n -> n.getType() == HrNotificationType.NOTICE
        && "s-everyone".equals(n.getShopId()) && "Notice: Shop closed on Sunday".equals(n.getText())));
    assertEquals(java.util.Set.of(e[0].getUserId(), e[1].getUserId()),
        banners.stream().map(HrNotification::getRecipientUserId)
            .collect(java.util.stream.Collectors.toSet()));
  }

  @Test
  void theAppListsItAndOpeningItCountsAsReadOnTheWeb() {
    Employee[] e = shop("s-read");
    CreateNoticeRequest important = notice(NoticeAudience.EVERYONE);
    important.setImportant(true);
    NoticeResponse sent = service.create(OWNER, "s-read", important);
    assertTrue(rows(sent.getId()).get(0).getText().startsWith("Important: "));

    List<WorkerNoticeResponse> mine = service.listOwn(e[0].getUserId());
    assertEquals(1, mine.size());
    assertTrue(mine.get(0).isImportant());
    assertFalse(mine.get(0).isRead());

    service.markRead(e[0].getUserId(), sent.getId());
    service.markRead(e[0].getUserId(), sent.getId());

    assertTrue(service.listOwn(e[0].getUserId()).get(0).isRead());
    assertFalse(service.listOwn(e[1].getUserId()).get(0).isRead());
    NoticeResponse detail = service.get(OWNER, "s-read", sent.getId());
    assertEquals(1, detail.getReadCount());
    // not read yet first
    assertEquals(List.of("Bala", "Asha"),
        detail.getRecipients().stream().map(NoticeRecipientResponse::getName).toList());
    assertEquals(List.of(false, true),
        detail.getRecipients().stream().map(NoticeRecipientResponse::isRead).toList());
    // Asha's banner is read too
    HrNotification ashaRow = rows(sent.getId()).stream()
        .filter(n -> e[0].getUserId().equals(n.getRecipientUserId())).findFirst().orElseThrow();
    assertTrue(ashaRow.getReadByUserIds().contains(e[0].getUserId()));
    assertEquals(1, service.list(OWNER, "s-read", 0, 20).getItems().get(0).getReadCount());
  }

  @Test
  void chosenGoesOnlyToThoseChosenAndRefusesSomeoneWhoCannotReadIt() {
    Employee[] e = shop("s-chosen");

    NoticeResponse sent = service.create(OWNER, "s-chosen",
        notice(NoticeAudience.CHOSEN, e[1].getId()));
    assertEquals(1, sent.getRecipientCount());
    assertTrue(service.listOwn(e[0].getUserId()).isEmpty());
    assertEquals(1, service.listOwn(e[1].getUserId()).size());
    assertThrows(ResourceNotFoundException.class,
        () -> service.markRead(e[0].getUserId(), sent.getId()));

    long before = it.template.count(new Query(), HrNotice.class);
    for (Employee cannot : List.of(e[2], e[3])) {
      assertThrows(ValidationException.class, () -> service.create(OWNER, "s-chosen",
          notice(NoticeAudience.CHOSEN, e[0].getId(), cannot.getId())));
    }
    assertThrows(ValidationException.class,
        () -> service.create(OWNER, "s-chosen", notice(NoticeAudience.CHOSEN)));
    assertEquals(before, it.template.count(new Query(), HrNotice.class));
  }

  @Test
  void everyoneWithNobodyOnTheAppIsRefused() {
    it.employee("s-nobody", "EMP-001", "Chitra", null);

    assertThrows(ValidationException.class,
        () -> service.create(OWNER, "s-nobody", notice(NoticeAudience.EVERYONE)));
  }

  @Test
  void withdrawingTakesItOutOfTheAppAndRemovesTheBanners() {
    Employee[] e = shop("s-withdraw");
    NoticeResponse sent = service.create(OWNER, "s-withdraw", notice(NoticeAudience.EVERYONE));

    NoticeResponse withdrawn = service.withdraw(OWNER, "s-withdraw", sent.getId());
    NoticeResponse again = service.withdraw(OWNER, "s-withdraw", sent.getId());

    assertEquals(NoticeStatus.WITHDRAWN, withdrawn.getStatus());
    assertNotNull(withdrawn.getWithdrawnAt());
    assertEquals(withdrawn.getWithdrawnAt(), again.getWithdrawnAt());
    assertTrue(service.listOwn(e[0].getUserId()).isEmpty());
    assertTrue(rows(sent.getId()).isEmpty());
    assertThrows(ResourceNotFoundException.class,
        () -> service.markRead(e[0].getUserId(), sent.getId()));
    // still listed on the web, as withdrawn
    assertEquals(NoticeStatus.WITHDRAWN,
        service.list(OWNER, "s-withdraw", 0, 20).getItems().get(0).getStatus());
  }

  @Test
  void anotherShopCannotSeeOrWithdrawIt() {
    shop("s-mine");
    NoticeResponse sent = service.create(OWNER, "s-mine", notice(NoticeAudience.EVERYONE));

    assertThrows(ResourceNotFoundException.class, () -> service.get(OWNER, "s-other", sent.getId()));
    assertThrows(ResourceNotFoundException.class,
        () -> service.withdraw(OWNER, "s-other", sent.getId()));
    assertTrue(service.list(OWNER, "s-other", 0, 20).getItems().isEmpty());
  }
}
